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
import org.springframework.http.HttpHeaders;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S2-06 end-to-end Sprint 2 regression integration tests against real PostgreSQL 16:
 * - OTP signup requires zero document uploads and never infers identity attributes
 * - Profile anti-spoofing + research group lifecycle
 * - DB-clock session idle touch refresh, idle timeout expiry, hard max_expires_at ceiling, and logout revocation
 * - Pending-admin MFA isolation -> enrollment session rotation -> student lock/unlock revocation & audit trail
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.auth.allowed-email-domains=example.invalid",
        "spring.mail.host=mailpit.invalid",
        "app.mail.allowlist-enabled=false",
        "app.otp.resend-cooldown-seconds=0"
})
class Sprint2AuthProfileRegressionIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "s2-06-admin@example.invalid";
    private static final String ADMIN_PASSWORD = "Sprint2Regression#2026!";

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
        reset(mailSender);
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        mvc.perform(post("/api/auth/send-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isOk());
        verify(mailSender, atLeastOnce()).send(captor.capture());
        Matcher matcher = OTP_REGEX.matcher(captor.getValue().getText());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private Cookie loginStudent(String email) throws Exception {
        Cookie xsrf = fetchCsrfCookie();
        String otp = sendOtpAndCaptureCode(xsrf, email);
        MvcResult res = mvc.perform(post("/api/auth/verify-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + otp + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").doesNotExist())
                .andReturn();
        Cookie session = res.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(session).isNotNull();
        assertThat(session.isHttpOnly()).isTrue();
        assertThat(session.getPath()).isEqualTo(AuthCookieHelper.SESSION_COOKIE_PATH);
        List<String> setCookies = res.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(setCookies).anySatisfy(header ->
                assertThat(header).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/api"));
        reset(mailSender);
        return session;
    }

    @Test
    void studentOtpSignupRequiresNoDocumentUploadAndCompletesProfileAndGroupLifecycle() throws Exception {
        String studentEmail = "s2-06-student@example.invalid";
        Cookie session = loginStudent(studentEmail);
        Cookie xsrf = fetchCsrfCookie();

        // Brand-new account created strictly via email + OTP with zero inferred fields or documents
        mvc.perform(get("/api/auth/me").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(studentEmail))
                .andExpect(jsonPath("$.data.role").value("STUDENT"))
                .andExpect(jsonPath("$.data.profileSelfDeclared").value(true))
                .andExpect(jsonPath("$.data.mssv").doesNotExist())
                .andExpect(jsonPath("$.data.facultyName").doesNotExist())
                .andExpect(jsonPath("$.data.token").doesNotExist());

        // Self-declared profile update ignores client-supplied role/email spoofing
        mvc.perform(put("/api/users/me/profile")
                        .cookie(xsrf, session)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "spoof@example.invalid",
                                  "role": "ADMIN",
                                  "fullName": "Sinh viên S2-06",
                                  "mssv": "50.01.104.000",
                                  "majorName": "Công nghệ giáo dục",
                                  "facultyName": "Khoa Khoa học Giáo dục",
                                  "academicYear": 2,
                                  "advisorName": "Cố vấn mẫu"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(studentEmail))
                .andExpect(jsonPath("$.data.fullName").value("Sinh viên S2-06"))
                .andExpect(jsonPath("$.data.mssv").value("50.01.104.000"))
                .andExpect(jsonPath("$.data.profileSelfDeclared").value(true));

        mvc.perform(get("/api/auth/me").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("STUDENT"));

        // Research group CRUD lifecycle
        MvcResult createdRes = mvc.perform(post("/api/groups")
                        .cookie(xsrf, session)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Nhóm Regression S2-06\",\"description\":\"Kiểm thử vòng đời\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long groupId = objectMapper.readTree(createdRes.getResponse().getContentAsString())
                .at("/data/id").asLong();

        mvc.perform(get("/api/groups").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(groupId));

        mvc.perform(put("/api/groups/" + groupId)
                        .cookie(xsrf, session)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Nhóm Regression S2-06 Updated\",\"description\":\"Đã cập nhật\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Nhóm Regression S2-06 Updated"));

        mvc.perform(delete("/api/groups/" + groupId)
                        .cookie(xsrf, session)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deleted").value(true));
    }

    @Test
    void sessionIdleTouchIdleExpiryMaxLifetimeCeilingAndLogoutAreEnforcedByDbClock() throws Exception {
        String email = "s2-06-session@example.invalid";
        Cookie session1 = loginStudent(email);

        // 1. Idle touch refresh emits Set-Cookie and keeps expires_at <= max_expires_at
        jdbc.update("UPDATE auth_sessions SET last_accessed_at = clock_timestamp() - interval '120 seconds'");
        MvcResult touchRes = mvc.perform(get("/api/auth/me").cookie(session1))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(touchRes.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                .anySatisfy(header -> assertThat(header).contains(AuthCookieHelper.SESSION_COOKIE_NAME + "="));
        Boolean withinCeiling = jdbc.queryForObject(
                "SELECT (expires_at <= max_expires_at) FROM auth_sessions WHERE revoked_at IS NULL",
                Boolean.class
        );
        assertThat(withinCeiling).isTrue();

        // 2. Idle timeout expiry rejects /me, /profile, and /groups immediately
        jdbc.update("UPDATE auth_sessions SET expires_at = clock_timestamp() - interval '1 second'");
        for (String path : List.of("/api/auth/me", "/api/users/me/profile", "/api/groups")) {
            mvc.perform(get(path).cookie(session1))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        }

        // 3. Hard max_expires_at ceiling cannot be bypassed by future expires_at
        Cookie session2 = loginStudent(email);
        jdbc.update("""
                UPDATE auth_sessions
                SET expires_at = clock_timestamp() + interval '1 hour',
                    max_expires_at = clock_timestamp() - interval '1 second'
                WHERE revoked_at IS NULL
                """);
        mvc.perform(get("/api/auth/me").cookie(session2))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // 4. Logout immediately revokes session cookie
        Cookie session3 = loginStudent(email);
        Cookie xsrf = fetchCsrfCookie();
        mvc.perform(post("/api/auth/logout")
                        .cookie(xsrf, session3)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loggedOut").value(true));
        mvc.perform(get("/api/users/me/profile").cookie(session3))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void adminMfaPendingIsolationAndStudentAccountLockRevokesActiveSessionEndToEnd() throws Exception {
        User admin = new User();
        admin.setEmail(ADMIN_EMAIL);
        admin.setFullName("S2-06 Admin");
        admin.setRole("ADMIN");
        admin.setTrustLevel(2);
        admin.setAccountStatus("ACTIVE");
        admin.setProfileSelfDeclared(false);
        admin = userRepository.saveAndFlush(admin);
        jdbc.update(
                "INSERT INTO admin_credentials (user_id, password_hash, failed_login_attempts, updated_at) VALUES (?, ?, 0, clock_timestamp())",
                admin.getId(),
                passwordEncoder.encode(ADMIN_PASSWORD)
        );

        Cookie xsrf = fetchCsrfCookie();
        MvcResult loginRes = mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mfaVerified").value(false))
                .andReturn();
        Cookie pendingSession = loginRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(pendingSession).isNotNull();

        // Pending-MFA admin is blocked from both business and admin routes
        for (String path : List.of("/api/users/me/profile", "/api/groups", "/api/surveys", "/api/admin/users")) {
            mvc.perform(get(path).cookie(pendingSession))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));
        }

        // Enroll TOTP MFA and rotate session
        MvcResult setupRes = mvc.perform(post("/api/admin/mfa/setup")
                        .cookie(xsrf, pendingSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andReturn();
        String base32Secret = objectMapper.readTree(setupRes.getResponse().getContentAsString())
                .at("/data/base32Secret").asText();
        long dbEpoch = jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM clock_timestamp())::bigint", Long.class);
        String code = totpCryptoService.computeTotpCode(base32Secret, Math.floorDiv(dbEpoch, 30L));

        MvcResult confirmRes = mvc.perform(post("/api/admin/mfa/confirm")
                        .cookie(xsrf, pendingSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie adminSession = confirmRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(adminSession).isNotNull();

        // Old pending session is revoked
        mvc.perform(get("/api/admin/users").cookie(pendingSession))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/users").cookie(adminSession))
                .andExpect(status().isOk());

        // Student logs in, then admin locks student -> immediate session revocation + blocked re-login
        String studentEmail = "s2-06-lock@example.invalid";
        Cookie studentSession = loginStudent(studentEmail);
        User student = userRepository.findByEmail(studentEmail).orElseThrow();

        mvc.perform(post("/api/admin/users/" + student.getId() + "/lock")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Regression lock test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountStatus").value("LOCKED"));

        for (String path : List.of("/api/auth/me", "/api/users/me/profile", "/api/groups")) {
            mvc.perform(get(path).cookie(studentSession))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.errorCode").value("ACCOUNT_LOCKED"));
        }

        String blockedOtp = sendOtpAndCaptureCode(xsrf, studentEmail);
        mvc.perform(post("/api/auth/verify-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + studentEmail + "\",\"otpCode\":\"" + blockedOtp + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_LOCKED"));

        // Admin unlocks student -> student can sign in again and audit trail captures all 3 events
        mvc.perform(post("/api/admin/users/" + student.getId() + "/unlock")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Regression unlock test\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountStatus").value("ACTIVE"));

        List<String> actions = jdbc.queryForList("SELECT action FROM audit_logs", String.class);
        assertThat(actions).contains("ADMIN_MFA_ENROLLED", "ACCOUNT_LOCKED", "ACCOUNT_UNLOCKED");

        Cookie unlockedSession = loginStudent(studentEmail);
        mvc.perform(get("/api/auth/me").cookie(unlockedSession))
                .andExpect(status().isOk());
    }
}
