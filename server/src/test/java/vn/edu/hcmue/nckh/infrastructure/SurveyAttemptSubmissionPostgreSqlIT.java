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

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S4-02 PostgreSQL 16 integration tests covering:
 * - Valid attempt submission -> PENDING, JP double-entry escrow (attempt_reserved -> student_pending + deferred_fee),
 *   idempotent replay & IDEMPOTENCY_CONFLICT, occupied-slot accounting, secretCompletionCode non-leakage
 * - TOO_FAST (< 50% duration) -> MANUAL_REVIEW with auto_approve_due_at = NULL; PAUSED survey allowing live attempt submit
 * - Format pre-check (0 tries burned), persistent 5-try code budget across abandon/retry,
 *   4 wrong + 5th right vs 5th wrong -> ATT_CODE_LOCKED + hold release, auth/MFA/CSRF/IDOR/expired/abandoned guards
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.auth.allowed-email-domains=example.invalid",
        "spring.mail.host=mailpit.invalid",
        "app.mail.allowlist-enabled=false",
        "app.otp.resend-cooldown-seconds=0",
        "app.participation.expiry-scheduler-enabled=false"
})
class SurveyAttemptSubmissionPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "s402-admin@example.invalid";
    private static final String VALID_PURPOSE = "Nghien cuu nop ma xac nhan hoan thanh tren luot giu suat co TTL.";
    private static final String VALID_CONSENT = "Nguoi tham gia tu nguyen va duoc bao mat thong tin theo muc dich NCKH.";
    private static final String SECRET_CODE = "S402-FORM-CODE";

    // Independent expected values from V7 pricing v1 (S tier: P=5,000, R=3,000, F=2,000, N=10 => 50,000)
    private static final long V1_PRICE = 5_000L;
    private static final long V1_REWARD = 3_000L;
    private static final long V1_FEE = 2_000L;
    private static final int TARGET_N = 10;
    private static final long HOLD_TOTAL = 50_000L;
    private static final long SEED_CREDIT = 500_000L;

    private final String testAdminCredential = "TestOnly-" + UUID.randomUUID();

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
        jdbc.execute("TRUNCATE TABLE attempt_code_idempotency, submissions, attempts, participations, ledger_entries, ledger_journals, wallet_holds, transactions, surveys, wallets RESTART IDENTITY CASCADE");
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
        admin.setFullName("S402 Admin");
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

    private Cookie enrollAdminMfa(Cookie pendingSession) throws Exception {
        Cookie xsrf = fetchCsrfCookie();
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
        Cookie verified = confirmRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(verified).isNotNull();
        return verified;
    }

    private void seedSimulatedCredit(Cookie xsrf, Cookie adminSession, Long userId, long amountVnd) throws Exception {
        mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetUserId": %d,
                                  "amountVnd": %d,
                                  "reason": "Seed credit for S4-02 IT",
                                  "idempotencyKey": "s402-seed-%s"
                                }
                                """.formatted(userId, amountVnd, UUID.randomUUID())))
                .andExpect(status().isOk());
    }

    private long createAndApproveSurvey(Cookie xsrf, Cookie creatorSession, Cookie adminSession, String title) throws Exception {
        MvcResult createRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "%s",
                                  "description": "Mo ta khao sat S4-02",
                                  "researchPurpose": "%s",
                                  "consentText": "%s",
                                  "externalFormUrl": "https://forms.example.invalid/%s",
                                  "durationMinutes": 5,
                                  "targetResponses": %d,
                                  "deadlineAt": "%s",
                                  "secretCompletionCode": "%s"
                                }
                                """.formatted(
                                title,
                                VALID_PURPOSE,
                                VALID_CONSENT,
                                UUID.randomUUID().toString().substring(0, 8),
                                TARGET_N,
                                Instant.now().plus(Duration.ofDays(3)),
                                SECRET_CODE
                        )))
                .andExpect(status().isOk())
                .andReturn();
        long surveyId = objectMapper.readTree(createRes.getResponse().getContentAsString()).at("/data/id").asLong();

        mvc.perform(post("/api/surveys/" + surveyId + "/submit-for-approval")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "confirmedPricingConfigVersion": 1,
                                  "confirmedTotalBudgetVnd": %d,
                                  "consentDisclaimerConfirmed": true
                                }
                                """.formatted(HOLD_TOTAL)))
                .andExpect(status().isOk());

        mvc.perform(post("/api/admin/surveys/" + surveyId + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"approve-" + UUID.randomUUID() + "\",\"note\":\"Approved for S4-02\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        return surveyId;
    }

    private long startAttempt(Cookie xsrf, Cookie studentSession, long surveyId, String idemKey) throws Exception {
        MvcResult res = mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"" + idemKey + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).at("/data/attemptId").asLong();
    }

    private void assertNoSecretLeakInAuditLogs() {
        List<String> leakedMeta = jdbc.queryForList(
                "SELECT metadata_json FROM audit_logs WHERE metadata_json LIKE ?",
                String.class,
                "%" + SECRET_CODE + "%"
        );
        List<String> leakedReason = jdbc.queryForList(
                "SELECT reason FROM audit_logs WHERE reason LIKE ?",
                String.class,
                "%" + SECRET_CODE + "%"
        );
        assertThat(leakedMeta).isEmpty();
        assertThat(leakedReason).isEmpty();
    }

    private void assertGlobalLedgerBalanced() {
        Long debit = jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE direction = 'DEBIT'", Long.class);
        Long credit = jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE direction = 'CREDIT'", Long.class);
        assertThat(debit).isEqualTo(credit);
    }

    @Test
    void validSubmitTransitionsToPendingPostsJpLedgerAndReplaysIdempotently() throws Exception {
        provisionAdmin();
        Cookie adminSession = enrollAdminMfa(loginAdminStep1());
        Cookie xsrf = fetchCsrfCookie();
        Cookie creatorSession = loginStudent("s402-creator@example.invalid", "S402 Creator");
        Cookie studentSession = loginStudent("s402-student@example.invalid", "S402 Student");
        Cookie otherSession = loginStudent("s402-other@example.invalid", "S402 Other");
        User creator = userRepository.findByEmail("s402-creator@example.invalid").orElseThrow();
        User student = userRepository.findByEmail("s402-student@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        long surveyId = createAndApproveSurvey(xsrf, creatorSession, adminSession, "Khao sat nop ma S4-02 chuan");
        Long holdId = jdbc.queryForObject("SELECT approval_hold_id FROM surveys WHERE id = ?", Long.class, surveyId);

        // Leave 1 slot remaining so PENDING submission occupies it and blocks other student
        jdbc.update("UPDATE surveys SET current_responses = 9 WHERE id = ?", surveyId);
        jdbc.update("UPDATE wallet_holds SET remaining_vnd = ? WHERE id = ?", V1_PRICE, holdId);

        long attemptId = startAttempt(xsrf, studentSession, surveyId, "s402-start-1");
        // Backdate started_at by 180s (>= 150s min duration for 5m survey) while keeping expires_at in future
        jdbc.update("UPDATE attempts SET started_at = clock_timestamp() - interval '180 seconds' WHERE id = ?", attemptId);

        MvcResult submitRes = mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + attemptId + "/submit")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\",\"idempotencyKey\":\"sub-ok-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attemptState").value("ATT_SUBMITTED"))
                .andExpect(jsonPath("$.data.submissionStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.tooFastFlag").value(false))
                .andExpect(jsonPath("$.data.autoApproveDueAt").isNotEmpty())
                .andExpect(jsonPath("$.data.reservedRewardVnd").value(V1_REWARD))
                .andReturn();
        String submitBody = submitRes.getResponse().getContentAsString();
        assertThat(submitBody).doesNotContain(SECRET_CODE);
        JsonNode subNode = objectMapper.readTree(submitBody).at("/data");
        long submissionId = subNode.get("submissionId").asLong();

        // Submission stores [VERIFIED] placeholder only (no plaintext secret)
        assertThat(jdbc.queryForObject("SELECT completion_code FROM submissions WHERE id = ?", String.class, submissionId))
                .isEqualTo("[VERIFIED]");
        // Survey started with HOLD_TOTAL (50,000) pending_balance; SQL only lowered hold remaining_vnd to V1_PRICE (5,000)
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, creator.getId()))
                .isEqualTo(HOLD_TOTAL - V1_PRICE);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, student.getId()))
                .isEqualTo(V1_REWARD);
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, student.getId()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM wallet_holds WHERE id = ?", String.class, holdId))
                .isEqualTo("ACTIVE");

        // Exact JP double-entry ledger lines
        long submitJournalId = jdbc.queryForObject("SELECT submit_journal_id FROM submissions WHERE id = ?", Long.class, submissionId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE journal_id = ? AND account_code = 'attempt_reserved' AND direction = 'DEBIT' AND amount_vnd = ?", Integer.class, submitJournalId, V1_PRICE)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE journal_id = ? AND account_code = 'student_pending' AND direction = 'CREDIT' AND amount_vnd = ?", Integer.class, submitJournalId, V1_REWARD)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE journal_id = ? AND account_code = 'deferred_fee' AND direction = 'CREDIT' AND amount_vnd = ?", Integer.class, submitJournalId, V1_FEE)).isEqualTo(1);

        // PENDING submission MUST keep the last slot occupied (other student blocked with SURVEY_FULL)
        mvc.perform(get("/api/surveys/catalog").cookie(otherSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].remainingSlots").value(0));
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, otherSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_FULL"));

        // Idempotent replay with same key & code (case-insensitive) returns exact same submission without incrementing code counter
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + attemptId + "/submit")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE.toLowerCase() + "\",\"idempotencyKey\":\"sub-ok-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.submissionId").value(submissionId))
                .andExpect(jsonPath("$.data.codeAttemptsUsed").value(1));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM submissions WHERE survey_id = ?", Integer.class, surveyId))
                .isEqualTo(1);

        // Same idempotencyKey with different code -> 409 IDEMPOTENCY_CONFLICT
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + attemptId + "/submit")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"OTHER-CODE-99\",\"idempotencyKey\":\"sub-ok-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        // Ensure secretCompletionCode never leaks in student-facing API responses or audit_logs
        assertThat(mvc.perform(get("/api/surveys/catalog").cookie(studentSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).doesNotContain(SECRET_CODE);
        assertThat(mvc.perform(get("/api/surveys/" + surveyId).cookie(studentSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).doesNotContain(SECRET_CODE);
        assertThat(mvc.perform(get("/api/surveys/" + surveyId + "/attempts/active").cookie(studentSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).doesNotContain(SECRET_CODE);
        assertThat(mvc.perform(get("/api/participations/me").cookie(studentSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).doesNotContain(SECRET_CODE);

        assertNoSecretLeakInAuditLogs();
        assertGlobalLedgerBalanced();
    }

    @Test
    void tooFastSubmitRoutesToManualReviewAndPausedSurveyAllowsActiveAttemptSubmit() throws Exception {
        provisionAdmin();
        Cookie adminSession = enrollAdminMfa(loginAdminStep1());
        Cookie xsrf = fetchCsrfCookie();
        Cookie creatorSession = loginStudent("fast-creator@example.invalid", "Fast Creator");
        Cookie studentSession = loginStudent("fast-student@example.invalid", "Fast Student");
        Cookie outsiderSession = loginStudent("fast-outsider@example.invalid", "Fast Outsider");
        User creator = userRepository.findByEmail("fast-creator@example.invalid").orElseThrow();
        User student = userRepository.findByEmail("fast-student@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        long surveyId = createAndApproveSurvey(xsrf, creatorSession, adminSession, "Khao sat PAUSED va TOO_FAST");
        long attemptId = startAttempt(xsrf, studentSession, surveyId, "fast-start-1");

        // Owner pauses survey while student holds a live ATT_STARTED attempt
        mvc.perform(post("/api/surveys/" + surveyId + "/pause")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"));

        // Student with live attempt can still view detail (without secretCompletionCode), outsider cannot
        String activeViewBody = mvc.perform(get("/api/surveys/" + surveyId).cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"))
                .andReturn().getResponse().getContentAsString();
        assertThat(activeViewBody).doesNotContain(SECRET_CODE);
        mvc.perform(get("/api/surveys/" + surveyId).cookie(outsiderSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Submitting immediately (elapsed < 150s) succeeds and routes to MANUAL_REVIEW with autoApproveDueAt = NULL
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + attemptId + "/submit")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\",\"idempotencyKey\":\"fast-sub-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attemptState").value("ATT_SUBMITTED"))
                .andExpect(jsonPath("$.data.submissionStatus").value("MANUAL_REVIEW"))
                .andExpect(jsonPath("$.data.tooFastFlag").value(true))
                .andExpect(jsonPath("$.data.autoApproveDueAt").doesNotExist());

        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, student.getId()))
                .isEqualTo(V1_REWARD);
        // Once attempt transitions to ATT_SUBMITTED, PAUSED survey detail is no longer visible to student (M-01 backend check)
        mvc.perform(get("/api/surveys/" + surveyId).cookie(studentSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
        assertNoSecretLeakInAuditLogs();
        assertGlobalLedgerBalanced();
    }

    @Test
    void codeBudgetPrecheckPersistenceLockoutReleaseAndNegativeGuards() throws Exception {
        provisionAdmin();
        Cookie xsrf = fetchCsrfCookie();
        Cookie pendingAdmin = loginAdminStep1();

        // Auth & MFA boundaries BEFORE enrollAdminMfa rotates pendingAdmin
        mvc.perform(post("/api/surveys/1/attempts/1/submit")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        mvc.perform(post("/api/surveys/1/attempts/1/submit")
                        .cookie(xsrf, pendingAdmin)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        Cookie adminSession = enrollAdminMfa(pendingAdmin);
        Cookie creatorSession = loginStudent("lock-creator@example.invalid", "Lock Creator");
        Cookie lockStudentSession = loginStudent("lock-student@example.invalid", "Lock Student");
        Cookie fifthOkSession = loginStudent("fifth-ok@example.invalid", "Fifth Ok");
        User creator = userRepository.findByEmail("lock-creator@example.invalid").orElseThrow();
        User lockStudent = userRepository.findByEmail("lock-student@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        long surveyId = createAndApproveSurvey(xsrf, creatorSession, adminSession, "Khao sat ngan sach 5 lan nhap ma");
        Long holdId = jdbc.queryForObject("SELECT approval_hold_id FROM surveys WHERE id = ?", Long.class, surveyId);

        long att1 = startAttempt(xsrf, lockStudentSession, surveyId, "lock-att-1");

        // Missing CSRF -> 403
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att1 + "/submit")
                        .cookie(lockStudentSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // Non-owner student -> 403 ACCESS_DENIED
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att1 + "/submit")
                        .cookie(xsrf, fifthOkSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Disallowed JSON field -> 400 UNSUPPORTED_FIELD
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att1 + "/submit")
                        .cookie(xsrf, lockStudentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\",\"durationSeconds\":999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("UNSUPPORTED_FIELD"));

        // Invalid formats MUST NOT burn code attempts
        for (String badFormat : List.of("", "SHORT", "bad code!")) {
            mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att1 + "/submit")
                            .cookie(xsrf, lockStudentSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"completionCode\":\"" + badFormat + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_CODE_FORMAT"));
        }
        assertThat(jdbc.queryForObject("SELECT code_attempts_used FROM participations WHERE survey_id = ? AND student_id = ?", Integer.class, surveyId, lockStudent.getId()))
                .isZero();

        // M-02: Wrong-code submit with idempotencyKey replays without burning extra tries; different code -> 409 IDEMPOTENCY_CONFLICT
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att1 + "/submit")
                        .cookie(xsrf, lockStudentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"WRONG-CODE-01\",\"idempotencyKey\":\"wrong-idem-1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_COMPLETION_CODE"));
        assertThat(jdbc.queryForObject("SELECT code_attempts_used FROM participations WHERE survey_id = ? AND student_id = ?", Integer.class, surveyId, lockStudent.getId()))
                .isEqualTo(1);
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att1 + "/submit")
                        .cookie(xsrf, lockStudentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"WRONG-CODE-01\",\"idempotencyKey\":\"wrong-idem-1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_COMPLETION_CODE"));
        assertThat(jdbc.queryForObject("SELECT code_attempts_used FROM participations WHERE survey_id = ? AND student_id = ?", Integer.class, surveyId, lockStudent.getId()))
                .isEqualTo(1);
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att1 + "/submit")
                        .cookie(xsrf, lockStudentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"WRONG-DIFF-99\",\"idempotencyKey\":\"wrong-idem-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        // Remaining 3 wrong valid-format codes persist counter (total 4/5, NOT rolled back on HTTP 400)
        for (int i = 2; i <= 4; i++) {
            mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att1 + "/submit")
                            .cookie(xsrf, lockStudentSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"completionCode\":\"WRONG-CODE-0" + i + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_COMPLETION_CODE"));
        }
        assertThat(jdbc.queryForObject("SELECT code_attempts_used FROM participations WHERE survey_id = ? AND student_id = ?", Integer.class, surveyId, lockStudent.getId()))
                .isEqualTo(4);

        // Abandon att1 & start att2 -> counter MUST remain 4/5
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att1 + "/abandon")
                        .cookie(xsrf, lockStudentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk());
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att1 + "/submit")
                        .cookie(xsrf, lockStudentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ATTEMPT_NOT_ACTIVE"));

        long att2 = startAttempt(xsrf, lockStudentSession, surveyId, "lock-att-2");
        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, holdId))
                .isEqualTo(HOLD_TOTAL - V1_PRICE);

        // 5th wrong code locks participation, marks ATT_CODE_LOCKED, and releases hold
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + att2 + "/submit")
                        .cookie(xsrf, lockStudentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"WRONG-CODE-05\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PARTICIPATION_CODE_LOCKED"));

        assertThat(jdbc.queryForObject("SELECT state FROM attempts WHERE id = ?", String.class, att2))
                .isEqualTo("ATT_CODE_LOCKED");
        assertThat(jdbc.queryForObject("SELECT code_locked FROM participations WHERE survey_id = ? AND student_id = ?", Boolean.class, surveyId, lockStudent.getId()))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, holdId))
                .isEqualTo(HOLD_TOTAL);

        // Separate student: 4 wrong codes + 5th CORRECT code succeeds!
        long okAtt = startAttempt(xsrf, fifthOkSession, surveyId, "fifth-ok-att");
        for (int i = 1; i <= 4; i++) {
            mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + okAtt + "/submit")
                            .cookie(xsrf, fifthOkSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"completionCode\":\"BAD-CODE-00" + i + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_COMPLETION_CODE"));
        }
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + okAtt + "/submit")
                        .cookie(xsrf, fifthOkSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\",\"idempotencyKey\":\"fifth-ok-sub\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.codeAttemptsUsed").value(5))
                .andExpect(jsonPath("$.data.attemptState").value("ATT_SUBMITTED"));

        // Expired attempt cannot submit
        Cookie expStudent = loginStudent("exp-sub@example.invalid", "Exp Student");
        long expAtt = startAttempt(xsrf, expStudent, surveyId, "exp-sub-att");
        jdbc.update("UPDATE attempts SET started_at = clock_timestamp() - interval '20 minutes', expires_at = clock_timestamp() - interval '1 minute' WHERE id = ?", expAtt);
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + expAtt + "/submit")
                        .cookie(xsrf, expStudent)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ATTEMPT_EXPIRED"));
        assertThat(jdbc.queryForObject("SELECT state FROM attempts WHERE id = ?", String.class, expAtt))
                .isEqualTo("ATT_EXPIRED");

        assertNoSecretLeakInAuditLogs();
        assertGlobalLedgerBalanced();
    }
}
