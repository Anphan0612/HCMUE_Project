package vn.edu.hcmue.nckh.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.hcmue.nckh.admin.TotpCryptoService;
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S2-04 PostgreSQL 16 integration tests covering:
 * - Student cannot self-elevate or call /api/admin/** (403 ACCESS_DENIED)
 * - Admin blocked from student OTP bypass (403 ADMIN_LOGIN_REQUIRED)
 * - Admin password login issues MFA-pending cookie (403 MFA_REQUIRED on admin APIs)
 * - TOTP setup + confirm rotates session, grants ROLE_ADMIN, returns 8 one-time recovery codes
 * - TOTP replay protection in same 30s window & REQUIRES_NEW brute-force lockout (429 MFA_LOCKED)
 * - Admin login brute-force lockout (429 ADMIN_LOGIN_RATE_LIMITED)
 * - Single-use recovery code concurrent race (CyclicBarrier) & regeneration
 * - Account lock revokes active sessions immediately, prevents self-lock, records audit_logs
 * - Cross-user IDOR protection on wallet, group, and non-ACTIVE survey
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.auth.allowed-email-domains=example.invalid",
        "spring.mail.host=mailpit.invalid",
        "app.mail.allowlist-enabled=false",
        "app.otp.resend-cooldown-seconds=0",
        "app.admin.login-max-failed-attempts=5",
        "app.mfa.max-failed-attempts=5"
})
class AdminRbacMfaPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "admin-it@example.invalid";
    private static final String ADMIN_PASSWORD = "AdminTestPassword#2026!";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TotpCryptoService totpCryptoService;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private JavaMailSender mailSender;

    @BeforeEach
    @AfterEach
    void cleanTables() {
        reset(mailSender);
        jdbc.update("DELETE FROM audit_logs");
        jdbc.update("DELETE FROM admin_recovery_codes");
        jdbc.update("DELETE FROM admin_mfa_secrets");
        jdbc.update("DELETE FROM admin_credentials");
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("DELETE FROM otp_rate_limit_events");
        jdbc.update("DELETE FROM otps");
        jdbc.update("DELETE FROM research_groups");
        jdbc.execute("TRUNCATE TABLE ledger_entries, ledger_journals, wallet_holds, transactions, submissions, surveys, wallets RESTART IDENTITY CASCADE");
        jdbc.update("DELETE FROM users WHERE email LIKE '%@example.invalid'");
    }

    private Cookie fetchCsrfCookie() throws Exception {
        MvcResult res = mvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie xsrf = res.getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrf).isNotNull();
        return xsrf;
    }

    private String sendOtpAndCaptureCode(Cookie xsrf, String email) throws Exception {
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        mvc.perform(post("/api/auth/send-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isOk());
        verify(mailSender).send(captor.capture());
        Matcher matcher = OTP_REGEX.matcher(captor.getValue().getText());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private Cookie loginStudent(String email, String fullName) throws Exception {
        Cookie xsrf = fetchCsrfCookie();
        String otp = sendOtpAndCaptureCode(xsrf, email);
        MvcResult res = mvc.perform(post("/api/auth/verify-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + otp + "\",\"fullName\":\"" + fullName + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie session = res.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(session).isNotNull();
        reset(mailSender);
        return session;
    }

    private User provisionAdmin() {
        User admin = new User();
        admin.setEmail(ADMIN_EMAIL);
        admin.setFullName("IT Admin");
        admin.setRole("ADMIN");
        admin.setTrustLevel(2);
        admin.setAccountStatus("ACTIVE");
        admin.setProfileSelfDeclared(false);
        User saved = userRepository.saveAndFlush(admin);

        jdbc.update(
                """
                INSERT INTO admin_credentials (user_id, password_hash, failed_login_attempts, updated_at)
                VALUES (?, ?, 0, clock_timestamp())
                """,
                saved.getId(),
                passwordEncoder.encode(ADMIN_PASSWORD)
        );
        return saved;
    }

    private Cookie loginAdminStep1() throws Exception {
        Cookie xsrf = fetchCsrfCookie();
        MvcResult res = mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("ADMIN"))
                .andExpect(jsonPath("$.data.mfaVerified").value(false))
                .andReturn();
        Cookie session = res.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(session).isNotNull();
        return session;
    }

    private record EnrolledAdmin(Cookie verifiedSession, String base32Secret, List<String> recoveryCodes) {}

    private EnrolledAdmin enrollAndVerifyAdmin() throws Exception {
        Cookie pendingSession = loginAdminStep1();
        Cookie xsrf = fetchCsrfCookie();

        MvcResult setupRes = mvc.perform(post("/api/admin/mfa/setup")
                        .cookie(xsrf, pendingSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode setupJson = objectMapper.readTree(setupRes.getResponse().getContentAsString());
        String base32Secret = setupJson.at("/data/base32Secret").asText();
        assertThat(base32Secret).isNotBlank();

        long dbEpoch = jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM clock_timestamp())::bigint", Long.class);
        String totp = totpCryptoService.computeTotpCode(base32Secret, Math.floorDiv(dbEpoch, 30L));

        MvcResult confirmRes = mvc.perform(post("/api/admin/mfa/confirm")
                        .cookie(xsrf, pendingSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + totp + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.mfaVerified").value(true))
                .andExpect(jsonPath("$.data.user.mfaEnrolled").value(true))
                .andExpect(jsonPath("$.data.recoveryCodes.length()").value(8))
                .andReturn();

        // Pending session must be revoked upon MFA elevation (session fixation defense)
        mvc.perform(get("/api/admin/users").cookie(pendingSession))
                .andExpect(status().isUnauthorized());

        Cookie verifiedSession = confirmRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(verifiedSession).isNotNull();

        JsonNode confirmJson = objectMapper.readTree(confirmRes.getResponse().getContentAsString());
        List<String> codes = objectMapper.convertValue(
                confirmJson.at("/data/recoveryCodes"),
                objectMapper.getTypeFactory().constructCollectionType(List.class, String.class)
        );
        return new EnrolledAdmin(verifiedSession, base32Secret, codes);
    }

    @Test
    void studentCannotSelfElevateOrAccessAdminApisAndAdminCannotBypassViaOtp() throws Exception {
        provisionAdmin();
        Cookie xsrf = fetchCsrfCookie();
        Cookie studentSession = loginStudent("student-rbac@example.invalid", "Student RBAC");

        // Attempt role injection through profile update (must remain STUDENT)
        mvc.perform(put("/api/users/me/profile")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Student RBAC\",\"role\":\"ADMIN\",\"accountStatus\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/auth/me").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("STUDENT"));

        mvc.perform(get("/api/admin/users").cookie(studentSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mvc.perform(get("/api/admin/audit-logs").cookie(studentSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mvc.perform(post("/api/admin/mfa/setup")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Admin cannot bypass password+MFA via student OTP login
        String adminOtp = sendOtpAndCaptureCode(xsrf, ADMIN_EMAIL);
        mvc.perform(post("/api/auth/verify-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"otpCode\":\"" + adminOtp + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ADMIN_LOGIN_REQUIRED"));
    }

    @Test
    void adminPendingSessionGetsMfaRequiredAndReplayAndLockoutAreEnforced() throws Exception {
        provisionAdmin();
        Cookie pendingSession = loginAdminStep1();
        Cookie xsrf = fetchCsrfCookie();

        // MFA-pending admin can inspect /api/auth/me but gets 403 MFA_REQUIRED on admin AND non-admin routes
        mvc.perform(get("/api/auth/me").cookie(pendingSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mfaVerified").value(false));

        mvc.perform(get("/api/admin/users").cookie(pendingSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        mvc.perform(post("/api/admin/mfa/recovery-codes/regenerate")
                        .cookie(xsrf, pendingSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"123456\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        mvc.perform(get("/api/users/me/profile").cookie(pendingSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        mvc.perform(put("/api/users/me/profile")
                        .cookie(xsrf, pendingSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Hijacked\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        mvc.perform(get("/api/surveys").cookie(pendingSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        mvc.perform(get("/api/groups").cookie(pendingSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        EnrolledAdmin enrolled = enrollAndVerifyAdmin();

        // Admin with verified MFA can access /api/admin/users
        mvc.perform(get("/api/admin/users").cookie(enrolled.verifiedSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        // Pin last_used_time_step to the current DB step so replay test is deterministic across 30s boundaries
        Cookie secondPending = loginAdminStep1();
        long dbEpoch = jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM clock_timestamp())::bigint", Long.class);
        long currentStep = Math.floorDiv(dbEpoch, 30L);
        jdbc.update("UPDATE admin_mfa_secrets SET last_used_time_step = ?", currentStep);
        String sameStepTotp = totpCryptoService.computeTotpCode(enrolled.base32Secret(), currentStep);
        mvc.perform(post("/api/admin/mfa/verify")
                        .cookie(xsrf, secondPending)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + sameStepTotp + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("MFA_CODE_REPLAYED"));

        // Brute-force wrong TOTP codes persist via REQUIRES_NEW and trigger 429 MFA_LOCKED at attempt 5
        String guaranteedWrongCode = "000000".equals(sameStepTotp) ? "111111" : "000000";
        for (int i = 0; i < 3; i++) {
            mvc.perform(post("/api/admin/mfa/verify")
                            .cookie(xsrf, secondPending)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"" + guaranteedWrongCode + "\"}"))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/admin/mfa/verify")
                        .cookie(xsrf, secondPending)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + guaranteedWrongCode + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("MFA_LOCKED"));

        // After MFA lockout expires, next single typo resets counter to 1 instead of immediate re-lockout
        jdbc.update("UPDATE admin_mfa_secrets SET locked_until = clock_timestamp() - interval '1 second'");
        mvc.perform(post("/api/admin/mfa/verify")
                        .cookie(xsrf, secondPending)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + guaranteedWrongCode + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_MFA_CODE"));
        Integer mfaAttemptsAfterExpiry = jdbc.queryForObject(
                "SELECT failed_attempts FROM admin_mfa_secrets",
                Integer.class
        );
        assertThat(mfaAttemptsAfterExpiry).isEqualTo(1);
    }

    @Test
    void recoveryCodeIsSingleUseUnderConcurrencyAndRegeneratesSafely() throws Exception {
        provisionAdmin();
        EnrolledAdmin enrolled = enrollAndVerifyAdmin();
        String targetCode = enrolled.recoveryCodes().getFirst();

        Cookie pending1 = loginAdminStep1();
        Cookie pending2 = loginAdminStep1();
        Cookie xsrf = fetchCsrfCookie();

        CyclicBarrier barrier = new CyclicBarrier(2);
        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger okCount = new AtomicInteger(0);
        AtomicInteger failCount = new AtomicInteger(0);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Runnable task1 = () -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    int status = mvc.perform(post("/api/admin/mfa/recover")
                                    .cookie(xsrf, pending1)
                                    .header("X-XSRF-TOKEN", xsrf.getValue())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"code\":\"" + targetCode + "\"}"))
                            .andReturn().getResponse().getStatus();
                    if (status == 200) okCount.incrementAndGet();
                    else failCount.incrementAndGet();
                } catch (Exception e) {
                    failCount.incrementAndGet();
                } finally {
                    done.countDown();
                }
            };
            Runnable task2 = () -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    int status = mvc.perform(post("/api/admin/mfa/recover")
                                    .cookie(xsrf, pending2)
                                    .header("X-XSRF-TOKEN", xsrf.getValue())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"code\":\"" + targetCode + "\"}"))
                            .andReturn().getResponse().getStatus();
                    if (status == 200) okCount.incrementAndGet();
                    else failCount.incrementAndGet();
                } catch (Exception e) {
                    failCount.incrementAndGet();
                } finally {
                    done.countDown();
                }
            };
            Future<?> f1 = pool.submit(task1);
            Future<?> f2 = pool.submit(task2);
            f1.get(10, TimeUnit.SECONDS);
            f2.get(10, TimeUnit.SECONDS);
            done.await(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(okCount.get()).isEqualTo(1);
        assertThat(failCount.get()).isEqualTo(1);

        Integer recoveryAuditCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'ADMIN_MFA_RECOVERY_USED'",
                Integer.class
        );
        assertThat(recoveryAuditCount).isEqualTo(1);

        // Pin last_used_time_step behind current DB step deterministically, then regenerate recovery codes
        long dbEpoch = jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM clock_timestamp())::bigint", Long.class);
        long currentStep = Math.floorDiv(dbEpoch, 30L);
        jdbc.update("UPDATE admin_mfa_secrets SET last_used_time_step = ?", currentStep - 2);
        String freshTotp = totpCryptoService.computeTotpCode(enrolled.base32Secret(), currentStep);
        MvcResult regenRes = mvc.perform(post("/api/admin/mfa/recovery-codes/regenerate")
                        .cookie(xsrf, enrolled.verifiedSession())
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + freshTotp + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recoveryCodes.length()").value(8))
                .andReturn();

        // Previously unused old recovery code must now fail
        String oldUnusedCode = enrolled.recoveryCodes().get(1);
        Cookie pending3 = loginAdminStep1();
        mvc.perform(post("/api/admin/mfa/recover")
                        .cookie(xsrf, pending3)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + oldUnusedCode + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_RECOVERY_CODE"));

        // New recovery code must succeed
        String newCode = objectMapper.readTree(regenRes.getResponse().getContentAsString())
                .at("/data/recoveryCodes/0").asText();
        mvc.perform(post("/api/admin/mfa/recover")
                        .cookie(xsrf, pending3)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + newCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.remainingRecoveryCodes").value(7));
    }

    @Test
    void adminLockRevokesStudentSessionImmediatelyPreventsSelfLockAndRecordsAudit() throws Exception {
        User admin = provisionAdmin();
        EnrolledAdmin enrolled = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        Cookie studentSession = loginStudent("locked-target@example.invalid", "Target Student");
        User target = userRepository.findByEmail("locked-target@example.invalid").orElseThrow();

        // Admin cannot self-lock
        mvc.perform(post("/api/admin/users/" + admin.getId() + "/lock")
                        .cookie(xsrf, enrolled.verifiedSession())
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Should fail self lock\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("CANNOT_LOCK_SELF"));

        // Admin cannot lock another ADMIN account
        User secondAdmin = new User();
        secondAdmin.setEmail("admin2-it@example.invalid");
        secondAdmin.setFullName("Second Admin");
        secondAdmin.setRole("ADMIN");
        secondAdmin.setTrustLevel(2);
        secondAdmin.setAccountStatus("ACTIVE");
        secondAdmin.setProfileSelfDeclared(false);
        secondAdmin = userRepository.saveAndFlush(secondAdmin);
        mvc.perform(post("/api/admin/users/" + secondAdmin.getId() + "/lock")
                        .cookie(xsrf, enrolled.verifiedSession())
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Should fail locking other admin\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CANNOT_LOCK_ADMIN"));

        // Search LIKE wildcards (% and _) must be matched literally, not as SQL wildcards
        User wildcardUser = new User();
        wildcardUser.setEmail("wild-card@example.invalid");
        wildcardUser.setFullName("Special %_ Name");
        wildcardUser.setRole("STUDENT");
        wildcardUser.setTrustLevel(1);
        wildcardUser.setAccountStatus("ACTIVE");
        wildcardUser.setProfileSelfDeclared(true);
        userRepository.saveAndFlush(wildcardUser);

        mvc.perform(get("/api/admin/users")
                        .param("search", "%_")
                        .cookie(enrolled.verifiedSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].email").value("wild-card@example.invalid"));

        // Admin locks student
        mvc.perform(post("/api/admin/users/" + target.getId() + "/lock")
                        .cookie(xsrf, enrolled.verifiedSession())
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Suspicious spam activity\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountStatus").value("LOCKED"));

        // Student's active session is immediately rejected
        mvc.perform(get("/api/auth/me").cookie(studentSession))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_LOCKED"));

        // Student cannot re-login while locked
        String otp = sendOtpAndCaptureCode(xsrf, "locked-target@example.invalid");
        mvc.perform(post("/api/auth/verify-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"locked-target@example.invalid\",\"otpCode\":\"" + otp + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_LOCKED"));

        // Audit logs contain ACCOUNT_LOCKED entry with actor & target
        mvc.perform(get("/api/admin/audit-logs?action=ACCOUNT_LOCKED&targetUserId=" + target.getId())
                        .cookie(enrolled.verifiedSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].reason").value("Suspicious spam activity"));

        // Admin unlocks student
        mvc.perform(post("/api/admin/users/" + target.getId() + "/unlock")
                        .cookie(xsrf, enrolled.verifiedSession())
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Resolved after review\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountStatus").value("ACTIVE"));
    }

    @Test
    void adminLoginBruteForceLockoutPersistsAcrossFailures() throws Exception {
        provisionAdmin();
        Cookie xsrf = fetchCsrfCookie();

        // Missing CSRF token on admin login must be rejected
        mvc.perform(post("/api/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        for (int i = 0; i < 4; i++) {
            mvc.perform(post("/api/admin/auth/login")
                            .cookie(xsrf)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"WrongPassword123!\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_ADMIN_CREDENTIALS"));
        }

        // 5th bad attempt triggers lockout
        mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"WrongPassword123!\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("ADMIN_LOGIN_RATE_LIMITED"));

        // Even the correct password is blocked while rate-limited
        mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("ADMIN_LOGIN_RATE_LIMITED"));

        // After lockout expires, a single typo resets failed_login_attempts to 1 (no immediate re-lockout)
        jdbc.update("UPDATE admin_credentials SET login_locked_until = clock_timestamp() - interval '1 second'");
        mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"WrongPassword123!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_ADMIN_CREDENTIALS"));
        Integer loginAttemptsAfterExpiry = jdbc.queryForObject(
                "SELECT failed_login_attempts FROM admin_credentials",
                Integer.class
        );
        assertThat(loginAttemptsAfterExpiry).isEqualTo(1);

        // Per-IP rate limit blocks further logins without flooding audit_logs
        jdbc.update("DELETE FROM otp_rate_limit_events WHERE bucket_type = 'ADMIN_LOGIN_IP'");
        for (int i = 0; i < 20; i++) {
            jdbc.update(
                    "INSERT INTO otp_rate_limit_events (bucket_type, bucket_key, created_at) VALUES ('ADMIN_LOGIN_IP', '127.0.0.1', clock_timestamp())"
            );
        }
        Integer auditBeforeIpBlock = jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class);
        mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("ADMIN_LOGIN_RATE_LIMITED"));
        Integer auditAfterIpBlock = jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class);
        assertThat(auditAfterIpBlock).isEqualTo(auditBeforeIpBlock);
    }

    @Test
    void crossUserIdorIsBlockedAcrossWalletGroupAndNonActiveSurvey() throws Exception {
        Cookie xsrf = fetchCsrfCookie();
        Cookie sessionA = loginStudent("student-a@example.invalid", "Student A");
        Cookie sessionB = loginStudent("student-b@example.invalid", "Student B");

        User studentB = userRepository.findByEmail("student-b@example.invalid").orElseThrow();

        // Student A cannot read Student B's wallet
        mvc.perform(get("/api/wallet/" + studentB.getId()).cookie(sessionA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Student B creates a group; Student A cannot update it
        MvcResult groupRes = mvc.perform(post("/api/groups")
                        .cookie(xsrf, sessionB)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Group B\",\"description\":\"Private test group\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long groupId = objectMapper.readTree(groupRes.getResponse().getContentAsString()).at("/data/id").asLong();

        mvc.perform(put("/api/groups/" + groupId)
                        .cookie(xsrf, sessionA)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Hijacked\",\"description\":\"Nope\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Non-ACTIVE survey belonging to Student B cannot be viewed by Student A
        Long draftSurveyId = jdbc.queryForObject(
                """
                INSERT INTO surveys (creator_id, title, external_form_url, duration_minutes, target_responses, current_responses,
                                     price_per_response, reward_per_response, total_budget, status, created_at, updated_at)
                VALUES (?, 'Private Draft', 'https://forms.example.invalid/draft', 5, 10, 0,
                        5000, 3000, 50000, 'PENDING_APPROVAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                RETURNING id
                """,
                Long.class,
                studentB.getId()
        );

        mvc.perform(get("/api/surveys/" + draftSurveyId).cookie(sessionA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Creator (Student B) can still view their own draft
        mvc.perform(get("/api/surveys/" + draftSurveyId).cookie(sessionB))
                .andExpect(status().isOk());

        // ACTIVE survey is visible to Student A, but secretCompletionCode must be redacted (DTO rule)
        Long activeSurveyId = jdbc.queryForObject(
                """
                INSERT INTO surveys (creator_id, title, external_form_url, duration_minutes, target_responses, current_responses,
                                     price_per_response, reward_per_response, total_budget, status, secret_completion_code, created_at, updated_at)
                VALUES (?, 'Active Survey', 'https://forms.example.invalid/active', 5, 10, 0,
                        5000, 3000, 50000, 'ACTIVE', 'SECRET-CODE-XYZ', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                RETURNING id
                """,
                Long.class,
                studentB.getId()
        );
        mvc.perform(get("/api/surveys/" + activeSurveyId).cookie(sessionA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secretCompletionCode").doesNotExist());
        mvc.perform(get("/api/surveys/" + activeSurveyId).cookie(sessionB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secretCompletionCode").value("SECRET-CODE-XYZ"));

        // GET /api/surveys must also redact secretCompletionCode for non-creators
        mvc.perform(get("/api/surveys").cookie(sessionA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(activeSurveyId))
                .andExpect(jsonPath("$.data[0].secretCompletionCode").doesNotExist());
        mvc.perform(get("/api/surveys").cookie(sessionB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(activeSurveyId))
                .andExpect(jsonPath("$.data[0].secretCompletionCode").value("SECRET-CODE-XYZ"));

        // POST /api/surveys returns SurveyResponse DTO (creator sees secretCompletionCode)
        jdbc.update(
                "INSERT INTO wallets (user_id, available_balance, pending_balance, total_earned, updated_at) VALUES (?, 200000, 0, 0, CURRENT_TIMESTAMP)",
                studentB.getId()
        );
        mvc.perform(post("/api/surveys?creatorId=" + studentB.getId())
                        .cookie(xsrf, sessionB)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "DTO Check Survey",
                                  "description": "Verify DTO response",
                                  "externalFormUrl": "https://forms.example.invalid/dto",
                                  "durationMinutes": 5,
                                  "targetResponses": 10,
                                  "secretCompletionCode": "DTO-SECRET-999"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secretCompletionCode").value("DTO-SECRET-999"));
    }
}
