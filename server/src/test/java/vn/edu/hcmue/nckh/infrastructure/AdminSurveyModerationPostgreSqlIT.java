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
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.hcmue.nckh.admin.AuditLogService;
import vn.edu.hcmue.nckh.admin.TotpCryptoService;
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S3-04 PostgreSQL 16 integration tests verifying:
 * - RBAC/MFA/CSRF boundaries on /api/admin/surveys/**
 * - AC1: Insufficient funds cannot transition to ACTIVE (stays PENDING_APPROVAL + SURVEY_APPROVAL_FAILED audit)
 * - AC2: Duplicate and concurrent approvals never hold budget twice (idempotent replay + CyclicBarrier race)
 * - AC3: Post-hold failure rolls back wallet, hold, journal, and status atomically
 * - AC4: Rejection requires mandatory 10..500 char reason and leaves wallet untouched (J0)
 * - AC5: All approve/reject/failure operations record immutable audits without secretCompletionCode
 * - Conflict-of-interest guard, expired deadline guard, provider/punycode flags, and V10 immutability trigger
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
class AdminSurveyModerationPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "mod-admin@example.invalid";
    private final String testAdminCredential = "TestOnly-" + UUID.randomUUID();
    private static final String VALID_PURPOSE = "Nghien cuu tac dong cua phuong phap hoc tap tich cuc den ket qua hoc tap.";
    private static final String VALID_CONSENT = "Nguoi tham gia tu nguyen, co quyen dung bat cu luc nao va du lieu chi phuc vu NCKH.";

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

    @MockitoSpyBean
    private AuditLogService auditLogService;

    @BeforeEach
    @AfterEach
    void cleanTables() {
        reset(mailSender);
        reset(auditLogService);
        jdbc.update("DELETE FROM audit_logs");
        jdbc.update("DELETE FROM admin_recovery_codes");
        jdbc.update("DELETE FROM admin_mfa_secrets");
        jdbc.update("DELETE FROM admin_credentials");
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("DELETE FROM otp_rate_limit_events");
        jdbc.update("DELETE FROM otps");
        jdbc.execute("TRUNCATE TABLE ledger_entries, ledger_journals, wallet_holds, transactions, submissions, surveys, wallets RESTART IDENTITY CASCADE");
        jdbc.update("DELETE FROM research_groups");
        jdbc.update("DELETE FROM pricing_configs WHERE version > 1");
        jdbc.update("UPDATE pricing_configs SET is_active = TRUE WHERE version = 1");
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

    private Cookie loginStudent(String email, String fullName) throws Exception {
        Cookie xsrf = fetchCsrfCookie();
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
        String otp = matcher.group(1);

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
        admin.setFullName("Moderation Admin");
        admin.setRole("ADMIN");
        admin.setTrustLevel(2);
        admin.setAccountStatus("ACTIVE");
        admin.setProfileSelfDeclared(false);
        User saved = userRepository.saveAndFlush(admin);
        jdbc.update(
                "INSERT INTO admin_credentials (user_id, password_hash, failed_login_attempts, updated_at) VALUES (?, ?, 0, clock_timestamp())",
                saved.getId(),
                passwordEncoder.encode(testAdminCredential)
        );
        return saved;
    }

    private Cookie loginAdminStep1() throws Exception {
        Cookie xsrf = fetchCsrfCookie();
        MvcResult res = mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + testAdminCredential + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie session = res.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(session).isNotNull();
        return session;
    }

    private Cookie enrollAndVerifyAdmin() throws Exception {
        Cookie pendingSession = loginAdminStep1();
        Cookie xsrf = fetchCsrfCookie();
        MvcResult setupRes = mvc.perform(post("/api/admin/mfa/setup")
                        .cookie(xsrf, pendingSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andReturn();
        String base32Secret = objectMapper.readTree(setupRes.getResponse().getContentAsString())
                .at("/data/base32Secret").asText();
        long dbEpoch = jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM clock_timestamp())::bigint", Long.class);
        String totp = totpCryptoService.computeTotpCode(base32Secret, Math.floorDiv(dbEpoch, 30L));

        MvcResult confirmRes = mvc.perform(post("/api/admin/mfa/confirm")
                        .cookie(xsrf, pendingSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + totp + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie verified = confirmRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(verified).isNotNull();
        return verified;
    }

    private long createAndSubmitSurvey(Cookie session, Cookie xsrf, String title, String formUrl, Instant deadlineAt) throws Exception {
        String deadlineField = deadlineAt == null ? "" : ", \"deadlineAt\": \"" + deadlineAt + "\"";
        MvcResult createRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, session)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "%s",
                                  "description": "Mo ta khao sat",
                                  "researchPurpose": "%s",
                                  "consentText": "%s",
                                  "externalFormUrl": "%s",
                                  "durationMinutes": 5,
                                  "targetResponses": 10,
                                  "secretCompletionCode": "SECRET-MOD-999"%s
                                }
                                """.formatted(title, VALID_PURPOSE, VALID_CONSENT, formUrl, deadlineField)))
                .andExpect(status().isOk())
                .andReturn();
        long surveyId = objectMapper.readTree(createRes.getResponse().getContentAsString()).at("/data/id").asLong();

        mvc.perform(post("/api/surveys/" + surveyId + "/submit-for-approval")
                        .cookie(xsrf, session)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":1,\"confirmedTotalBudgetVnd\":50000,\"consentDisclaimerConfirmed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING_APPROVAL"));
        return surveyId;
    }

    private void grantWalletBalance(Cookie adminSession, Cookie xsrf, long userId, long amountVnd, String key) throws Exception {
        mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetUserId": %d,
                                  "amountVnd": %d,
                                  "reason": "Seed creator wallet for S3-04 moderation test",
                                  "idempotencyKey": "%s"
                                }
                                """.formatted(userId, amountVnd, key)))
                .andExpect(status().isOk());
    }

    @Test
    void rbacMfaAndCsrfProtectModerationEndpoints() throws Exception {
        Cookie studentSession = loginStudent("mod-rbac-sv@example.invalid", "RBAC Student");
        Cookie xsrf = fetchCsrfCookie();

        mvc.perform(get("/api/admin/surveys"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mvc.perform(get("/api/admin/surveys").cookie(studentSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        provisionAdmin();
        Cookie pendingSession = loginAdminStep1();
        mvc.perform(get("/api/admin/surveys").cookie(pendingSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        mvc.perform(post("/api/admin/surveys/1/approve")
                        .cookie(xsrf, pendingSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"k-mfa-block\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        Cookie adminSession = enrollAndVerifyAdmin();
        mvc.perform(post("/api/admin/surveys/1/approve")
                        .cookie(xsrf, adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"k-no-csrf\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));
    }

    @Test
    void insufficientFundsKeepsSurveyPendingAndAuditsFailure() throws Exception {
        Cookie creatorSession = loginStudent("mod-poor@example.invalid", "Poor Creator");
        User creator = userRepository.findByEmail("mod-poor@example.invalid").orElseThrow();
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        // Creator only has 10,000 VND; survey requires 50,000 VND
        grantWalletBalance(adminSession, xsrf, creator.getId(), 10_000L, "credit-poor-1");
        long surveyId = createAndSubmitSurvey(
                creatorSession,
                xsrf,
                "Insufficient Funds Survey",
                "https://xn--forms-bqa.example.invalid/test",
                Instant.now().plus(Duration.ofDays(7))
        );

        // Moderation queue flags unknown provider + punycode and redacts secretCompletionCode
        mvc.perform(get("/api/admin/surveys").cookie(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(surveyId))
                .andExpect(jsonPath("$.data.items[0].creatorAvailableBalanceVnd").value(10000))
                .andExpect(jsonPath("$.data.items[0].knownFormProvider").value(false))
                .andExpect(jsonPath("$.data.items[0].punycodeHost").value(true))
                .andExpect(jsonPath("$.data.items[0].secretCompletionCode").doesNotExist());

        // Attempt approval -> 400 INSUFFICIENT_FUNDS
        mvc.perform(post("/api/admin/surveys/" + surveyId + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"approve-poor-1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_FUNDS"));

        // Survey stays PENDING_APPROVAL and NOT public
        assertThat(jdbc.queryForObject("SELECT status FROM surveys WHERE id = ?", String.class, surveyId))
                .isEqualTo("PENDING_APPROVAL");
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(10_000L);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wallet_holds", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals WHERE event_type = 'HOLD_BUDGET'", Integer.class)).isZero();

        mvc.perform(get("/api/surveys").cookie(creatorSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        // Failure recorded via detached audit
        Integer failedAudits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'SURVEY_APPROVAL_FAILED' AND target_user_id = ?",
                Integer.class,
                creator.getId()
        );
        assertThat(failedAudits).isEqualTo(1);
    }

    @Test
    void atomicApproveIdempotentReplayConcurrentRaceAndV10Trigger() throws Exception {
        Cookie creatorSession = loginStudent("mod-creator@example.invalid", "Survey Creator");
        Cookie otherStudentSession = loginStudent("mod-viewer@example.invalid", "Student Viewer");
        User creator = userRepository.findByEmail("mod-creator@example.invalid").orElseThrow();
        User admin = provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        grantWalletBalance(adminSession, xsrf, creator.getId(), 150_000L, "credit-mod-1");
        long survey1Id = createAndSubmitSurvey(
                creatorSession,
                xsrf,
                "Atomic Approval Survey 1",
                "https://docs.google.com/forms/d/e/Valid1/viewform",
                Instant.now().plus(Duration.ofDays(10))
        );

        // Approve #1 -> 200 OK, ACTIVE, hold created, 50k moved available -> pending
        MvcResult approveRes = mvc.perform(post("/api/admin/surveys/" + survey1Id + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"approve-s1-key\",\"note\":\"Verified form and consent\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.knownFormProvider").value(true))
                .andExpect(jsonPath("$.data.punycodeHost").value(false))
                .andExpect(jsonPath("$.data.approvalHoldId").isNumber())
                .andExpect(jsonPath("$.data.approvalJournalId").isNumber())
                .andReturn();

        JsonNode approvedData = objectMapper.readTree(approveRes.getResponse().getContentAsString()).at("/data");
        long holdId = approvedData.get("approvalHoldId").asLong();
        long journalId = approvedData.get("approvalJournalId").asLong();

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(100_000L);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(50_000L);

        // Balanced double-entry journal check
        Long debitSum = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE journal_id = ? AND direction = 'DEBIT'",
                Long.class, journalId
        );
        Long creditSum = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE journal_id = ? AND direction = 'CREDIT'",
                Long.class, journalId
        );
        assertThat(debitSum).isEqualTo(50_000L);
        assertThat(creditSum).isEqualTo(50_000L);

        // Public ACTIVE list shows survey without leaking secretCompletionCode or admin email
        mvc.perform(get("/api/surveys").cookie(otherStudentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(survey1Id))
                .andExpect(jsonPath("$.data[0].secretCompletionCode").doesNotExist())
                .andExpect(jsonPath("$.data[0].approvedBy").doesNotExist())
                .andExpect(jsonPath("$.data[0].approvedByEmail").doesNotExist());

        // Idempotent replay with SAME key -> 200 OK, SAME hold/journal, zero second deduction
        mvc.perform(post("/api/admin/surveys/" + survey1Id + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"approve-s1-key\",\"note\":\"Retry\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approvalHoldId").value(holdId))
                .andExpect(jsonPath("$.data.approvalJournalId").value(journalId));

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(100_000L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wallet_holds WHERE survey_id = ?", Integer.class, survey1Id))
                .isEqualTo(1);

        // Replay with DIFFERENT key -> 409 SURVEY_NOT_PENDING_APPROVAL
        mvc.perform(post("/api/admin/surveys/" + survey1Id + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"approve-s1-other\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_PENDING_APPROVAL"));

        // Audit SURVEY_APPROVED exists and omits secretCompletionCode
        List<String> approveMeta = jdbc.queryForList(
                "SELECT metadata_json FROM audit_logs WHERE action = 'SURVEY_APPROVED'",
                String.class
        );
        assertThat(approveMeta).hasSize(1);
        assertThat(approveMeta.get(0)).doesNotContain("SECRET-MOD-999");

        // S304-F1: Cannot reverse HOLD_BUDGET journal while linked survey is ACTIVE
        mvc.perform(post("/api/admin/ledger/journals/" + journalId + "/reverse")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Attempt to reverse active survey hold\",\"idempotencyKey\":\"rev-active-hold-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_ACTIVE_HOLD_NOT_REVERSIBLE"));

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(100_000L);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(50_000L);
        assertThat(jdbc.queryForObject("SELECT status FROM wallet_holds WHERE id = ?", String.class, holdId))
                .isEqualTo("ACTIVE");

        // V10 trigger blocks mutating approval decision fields and reverting ACTIVE -> PENDING_APPROVAL
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE surveys SET approval_hold_id = NULL WHERE id = ?",
                survey1Id
        )).isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("SURVEY_MODERATION_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE surveys SET approval_note = 'Tampered note' WHERE id = ?",
                survey1Id
        )).isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("SURVEY_MODERATION_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE surveys SET status = 'PENDING_APPROVAL' WHERE id = ?",
                survey1Id
        )).isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("SURVEY_MODERATION_IMMUTABLE");

        // Concurrent 2-thread approval race with two different keys -> exactly 1 succeeds (200), 1 fails (409)
        long survey2Id = createAndSubmitSurvey(
                creatorSession,
                xsrf,
                "Concurrent Approval Race Survey",
                "https://forms.office.com/r/RaceTest1",
                Instant.now().plus(Duration.ofDays(10))
        );

        // S304-F2: Student attempting to poison reserved system idempotency key via withdraw is blocked
        for (String poisonedKey : List.of("survey-approval-hold:" + survey2Id, "sys:survey-approval-hold:" + survey2Id)) {
            mvc.perform(post("/api/wallet/" + creator.getId() + "/withdraw")
                            .cookie(xsrf, creatorSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "amountVnd": 30000,
                                      "bankInfo": "VCB 1234567890",
                                      "idempotencyKey": "%s"
                                    }
                                    """.formatted(poisonedKey)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("RESERVED_IDEMPOTENCY_KEY"));
        }

        // S304-F4: Reusing approval idempotencyKey from survey #1 on survey #2 -> 409 IDEMPOTENCY_CONFLICT
        mvc.perform(post("/api/admin/surveys/" + survey2Id + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"approve-s1-key\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        CountDownLatch done = new CountDownLatch(2);
        try {
            Future<Integer> f1 = pool.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    return mvc.perform(post("/api/admin/surveys/" + survey2Id + "/approve")
                                    .cookie(xsrf, adminSession)
                                    .header("X-XSRF-TOKEN", xsrf.getValue())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"race-key-a\"}"))
                            .andReturn().getResponse().getStatus();
                } finally {
                    done.countDown();
                }
            });
            Future<Integer> f2 = pool.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    return mvc.perform(post("/api/admin/surveys/" + survey2Id + "/approve")
                                    .cookie(xsrf, adminSession)
                                    .header("X-XSRF-TOKEN", xsrf.getValue())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"race-key-b\"}"))
                            .andReturn().getResponse().getStatus();
                } finally {
                    done.countDown();
                }
            });
            assertThat(done.await(15, TimeUnit.SECONDS)).isTrue();
            assertThat(List.of(f1.get(), f2.get())).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }

        // Wallet deducted ONLY ONCE more (100k -> 50k), exactly 1 hold for survey #2
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(50_000L);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(100_000L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wallet_holds WHERE survey_id = ?", Integer.class, survey2Id))
                .isEqualTo(1);
        assertThat(admin.getId()).isNotNull();
    }

    @Test
    void failureAfterHoldRollsBackWalletHoldJournalAndStatusAtomically() throws Exception {
        Cookie creatorSession = loginStudent("mod-rollback@example.invalid", "Rollback Creator");
        User creator = userRepository.findByEmail("mod-rollback@example.invalid").orElseThrow();
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        grantWalletBalance(adminSession, xsrf, creator.getId(), 100_000L, "credit-rollback-1");
        long surveyId = createAndSubmitSurvey(
                creatorSession,
                xsrf,
                "Rollback On Audit Failure",
                "https://forms.gle/RollbackTest1",
                Instant.now().plus(Duration.ofDays(5))
        );

        // Simulate failure inside the transaction right after ledger hold (at SURVEY_APPROVED audit insert)
        doThrow(new RuntimeException("Simulated audit failure after hold"))
                .when(auditLogService)
                .record(eq("SURVEY_APPROVED"), any(), any(), any(), any(), any());

        try {
            mvc.perform(post("/api/admin/surveys/" + surveyId + "/approve")
                            .cookie(xsrf, adminSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"idempotencyKey\":\"approve-rollback-1\"}"))
                    .andExpect(status().isInternalServerError());
        } finally {
            reset(auditLogService);
        }

        // Everything inside the transaction must be rolled back completely
        assertThat(jdbc.queryForObject("SELECT status FROM surveys WHERE id = ?", String.class, surveyId))
                .isEqualTo("PENDING_APPROVAL");
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(100_000L);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wallet_holds WHERE survey_id = ?", Integer.class, surveyId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals WHERE event_type = 'HOLD_BUDGET'", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transactions WHERE type = 'HOLD_BUDGET'", Integer.class))
                .isZero();
        List<String> failedMeta = jdbc.queryForList(
                "SELECT metadata_json FROM audit_logs WHERE action = 'SURVEY_APPROVAL_FAILED'",
                String.class
        );
        assertThat(failedMeta).hasSize(1);
        assertThat(failedMeta.get(0)).doesNotContain("SECRET-MOD-999");
    }

    @Test
    void rejectRequiresReasonBlocksSelfModerationAndEnforcesTerminalTrigger() throws Exception {
        Cookie creatorSession = loginStudent("mod-reject@example.invalid", "Reject Creator");
        User creator = userRepository.findByEmail("mod-reject@example.invalid").orElseThrow();
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        grantWalletBalance(adminSession, xsrf, creator.getId(), 100_000L, "credit-reject-1");
        long surveyId = createAndSubmitSurvey(
                creatorSession,
                xsrf,
                "Survey To Be Rejected",
                "https://docs.google.com/forms/d/e/Reject1/viewform",
                Instant.now().plus(Duration.ofDays(5))
        );

        // Blank / short / whitespace-only reason rejected
        mvc.perform(post("/api/admin/surveys/" + surveyId + "/reject")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"qua ngan\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mvc.perform(post("/api/admin/surveys/" + surveyId + "/reject")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"               \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        // Invalid status filter rejected & LIKE wildcard search escaped
        mvc.perform(get("/api/admin/surveys?status=NO_SUCH_STATUS").cookie(adminSession))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mvc.perform(get("/api/admin/surveys?status=PENDING_APPROVAL&search=%25_").cookie(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));

        // Valid rejection -> REJECTED, wallet untouched (J0), audit SURVEY_REJECTED (omits secretCompletionCode)
        mvc.perform(post("/api/admin/surveys/" + surveyId + "/reject")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Bieu mau ngoai chua tat thu thap email sinh vien\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectionReason").value("Bieu mau ngoai chua tat thu thap email sinh vien"));

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(100_000L);
        List<String> rejectMeta = jdbc.queryForList(
                "SELECT metadata_json FROM audit_logs WHERE action = 'SURVEY_REJECTED'",
                String.class
        );
        assertThat(rejectMeta).hasSize(1);
        assertThat(rejectMeta.get(0)).doesNotContain("SECRET-MOD-999");

        // Rejecting already-rejected survey returns 409
        mvc.perform(post("/api/admin/surveys/" + surveyId + "/reject")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Thu tu choi lai lan thu hai\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_PENDING_APPROVAL"));

        // Terminal trigger blocks reopening rejected survey
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE surveys SET status = 'ACTIVE' WHERE id = ?",
                surveyId
        )).isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("SURVEY_MODERATION_IMMUTABLE");

        // Admin cannot approve or reject their OWN survey (conflict-of-interest)
        long ownSurveyId = createAndSubmitSurvey(
                adminSession,
                xsrf,
                "Admin Own Survey Conflict",
                "https://docs.google.com/forms/d/e/OwnSurvey/viewform",
                Instant.now().plus(Duration.ofDays(5))
        );
        mvc.perform(post("/api/admin/surveys/" + ownSurveyId + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"own-approve-1\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CANNOT_MODERATE_OWN_SURVEY"));
        mvc.perform(post("/api/admin/surveys/" + ownSurveyId + "/reject")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Tu tu choi khao sat cua chinh minh\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CANNOT_MODERATE_OWN_SURVEY"));

        // Expired deadline cannot be approved (409 SURVEY_DEADLINE_PASSED)
        long expiredSurveyId = createAndSubmitSurvey(
                creatorSession,
                xsrf,
                "Expired Deadline Survey",
                "https://docs.google.com/forms/d/e/Expired/viewform",
                Instant.now().plus(Duration.ofDays(2))
        );
        jdbc.update("UPDATE surveys SET deadline_at = clock_timestamp() - interval '1 hour' WHERE id = ?", expiredSurveyId);
        mvc.perform(post("/api/admin/surveys/" + expiredSurveyId + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"expired-approve-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_DEADLINE_PASSED"));
    }
}
