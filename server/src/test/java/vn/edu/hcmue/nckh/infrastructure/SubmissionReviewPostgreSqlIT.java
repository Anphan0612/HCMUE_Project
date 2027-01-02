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
import vn.edu.hcmue.nckh.survey.SubmissionReviewService;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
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
 * S4-03 PostgreSQL 16 integration tests covering:
 * - Owner approve (JA) double-entry settlement, idempotency replay, IDEMPOTENCY_CONFLICT,
 *   double-review guard, non-owner 403, student history & secretCompletionCode non-leakage
 * - Owner reject (JR) validation, zero reward/fee, rejection_reserve & slot retention,
 *   3-business-day appeal deadline (Asia/Ho_Chi_Minh), replay & conflict guards
 * - Independent MFA-verified admin MANUAL_REVIEW flow, owner MANUAL_REVIEW_ADMIN_ONLY,
 *   ADMIN_CONFLICT_OF_INTEREST, MFA_REQUIRED, and SUBMISSION_NOT_IN_MANUAL_REVIEW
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
class SubmissionReviewPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String ADMIN_EMAIL = "s403-admin@example.invalid";
    private static final String CONFLICT_ADMIN_EMAIL = "s403-conflict-admin@example.invalid";
    private static final String VALID_PURPOSE = "Nghien cuu kiem duyet phan hoi va lich su sinh vien theo S4-03.";
    private static final String VALID_CONSENT = "Nguoi tham gia tu nguyen va duoc bao mat thong tin theo muc dich NCKH.";
    private static final String SECRET_CODE = "S403-SECRET-CODE";

    // Independent expected values from V7 pricing v1 (S tier: P=5,000, R=3,000, F=2,000, N=10 => HOLD=50,000)
    private static final long V1_PRICE = 5_000L;
    private static final long V1_REWARD = 3_000L;
    private static final long V1_FEE = 2_000L;
    private static final int TARGET_N = 10;
    private static final long HOLD_TOTAL = 50_000L;
    private static final long SEED_CREDIT = 500_000L;

    private final String testAdminCredential = "TestOnly-" + UUID.randomUUID();
    private final String testConflictAdminCredential = "TestOnly-" + UUID.randomUUID();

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

    private User provisionAdmin(String email, String fullName, String rawPassword) {
        User admin = new User();
        admin.setEmail(email);
        admin.setFullName(fullName);
        admin.setRole("ADMIN");
        admin.setTrustLevel(2);
        admin.setAccountStatus("ACTIVE");
        admin.setProfileSelfDeclared(false);
        User saved = userRepository.saveAndFlush(admin);
        jdbc.update(
                "INSERT INTO admin_credentials (user_id, password_hash, failed_login_attempts, updated_at) VALUES (?, ?, 0, clock_timestamp())",
                saved.getId(),
                passwordEncoder.encode(rawPassword)
        );
        return saved;
    }

    private Cookie loginAdminStep1(String email, String rawPassword) throws Exception {
        Cookie xsrf = fetchCsrfCookie();
        MvcResult res = mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + rawPassword + "\"}"))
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
                                  "reason": "Seed credit for S4-03 IT",
                                  "idempotencyKey": "s403-seed-%s"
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
                                  "description": "Mo ta khao sat S4-03",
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
                        .content("{\"idempotencyKey\":\"approve-" + UUID.randomUUID() + "\",\"note\":\"Approved for S4-03\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        return surveyId;
    }

    private long startAndSubmitAttempt(Cookie xsrf, Cookie studentSession, long surveyId, boolean tooFast) throws Exception {
        MvcResult startRes = mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"start-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        long attemptId = objectMapper.readTree(startRes.getResponse().getContentAsString()).at("/data/attemptId").asLong();

        if (!tooFast) {
            // Backdate started_at by 180s (min_duration_seconds for 5-min survey = 150s)
            jdbc.update("UPDATE attempts SET started_at = started_at - INTERVAL '180 seconds' WHERE id = ?", attemptId);
        }

        MvcResult submitRes = mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + attemptId + "/submit")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + SECRET_CODE + "\",\"idempotencyKey\":\"sub-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(submitRes.getResponse().getContentAsString()).at("/data/submissionId").asLong();
    }

    private void assertGlobalLedgerBalanced() {
        Long debit = jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE direction = 'DEBIT'", Long.class);
        Long credit = jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE direction = 'CREDIT'", Long.class);
        assertThat(debit).isEqualTo(credit);
    }

    private void assertNoSecretLeakInAuditLogs() {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE COALESCE(metadata_json,'') LIKE ? OR COALESCE(reason,'') LIKE ?",
                Integer.class,
                "%" + SECRET_CODE + "%",
                "%" + SECRET_CODE + "%"
        );
        assertThat(count).isZero();
    }

    private static Instant expectedBusinessDaysLaterVn(Instant noticeAt, int days) {
        ZonedDateTime cursor = noticeAt.atZone(VN_ZONE);
        int added = 0;
        while (added < days) {
            cursor = cursor.plusDays(1);
            DayOfWeek dow = cursor.getDayOfWeek();
            if (dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY) {
                added++;
            }
        }
        return cursor.toInstant();
    }

    @Test
    void ownerApprovePostsBalancedJaPreventsDoubleReviewAndUpdatesStudentHistory() throws Exception {
        provisionAdmin(ADMIN_EMAIL, "S403 Admin", testAdminCredential);
        Cookie adminSession = enrollAdminMfa(loginAdminStep1(ADMIN_EMAIL, testAdminCredential));
        Cookie creatorSession = loginStudent("s403-creator@example.invalid", "Creator S403");
        Cookie studentSession = loginStudent("s403-student@example.invalid", "Student S403");
        Cookie outsiderSession = loginStudent("s403-outsider@example.invalid", "Outsider S403");
        Cookie xsrf = fetchCsrfCookie();

        User creator = userRepository.findByEmail("s403-creator@example.invalid").orElseThrow();
        User student = userRepository.findByEmail("s403-student@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        long surveyId = createAndApproveSurvey(xsrf, creatorSession, adminSession, "S403 Approve Flow");
        long submissionId = startAndSubmitAttempt(xsrf, studentSession, surveyId, false);

        // Non-owner cannot list or approve
        mvc.perform(get("/api/surveys/" + surveyId + "/submissions").cookie(outsiderSession))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/approve")
                        .cookie(xsrf, outsiderSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"outsider-try\"}"))
                .andExpect(status().isForbidden());

        // Owner sees attemptRef and no secretCompletionCode
        MvcResult listRes = mvc.perform(get("/api/surveys/" + surveyId + "/submissions").cookie(creatorSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pendingCount").value(1))
                .andExpect(jsonPath("$.data.page.items[0].attemptRef").isNotEmpty())
                .andReturn();
        assertThat(listRes.getResponse().getContentAsString()).doesNotContain(SECRET_CODE);

        // Owner approves PENDING -> JA posting
        String approveBody = "{\"reviewNote\":\"Matched external response\",\"idempotencyKey\":\"apr-key-1\"}";
        MvcResult approveRes = mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/approve")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(approveBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.reviewerRole").value("CREATOR"))
                .andReturn();
        long journalId = objectMapper.readTree(approveRes.getResponse().getContentAsString())
                .at("/data/decisionJournalId").asLong();
        assertThat(journalId).isPositive();

        // Wallet & survey counters match independent expected values
        Long studentPending = jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, student.getId());
        Long studentAvail = jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, student.getId());
        Long studentEarned = jdbc.queryForObject("SELECT total_earned FROM wallets WHERE user_id = ?", Long.class, student.getId());
        Integer currentResponses = jdbc.queryForObject("SELECT current_responses FROM surveys WHERE id = ?", Integer.class, surveyId);
        assertThat(studentPending).isEqualTo(0L);
        assertThat(studentAvail).isEqualTo(V1_REWARD);
        assertThat(studentEarned).isEqualTo(V1_REWARD);
        assertThat(currentResponses).isEqualTo(1);

        // Verify JA ledger entries exactly
        Long debitPending = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE journal_id = ? AND account_code = 'student_pending' AND direction = 'DEBIT'",
                Long.class, journalId);
        Long debitDeferred = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE journal_id = ? AND account_code = 'deferred_fee' AND direction = 'DEBIT'",
                Long.class, journalId);
        Long creditAvail = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE journal_id = ? AND account_code = 'student_available' AND direction = 'CREDIT'",
                Long.class, journalId);
        Long creditRevenue = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE journal_id = ? AND account_code = 'platform_revenue' AND direction = 'CREDIT'",
                Long.class, journalId);
        assertThat(debitPending).isEqualTo(V1_REWARD);
        assertThat(debitDeferred).isEqualTo(V1_FEE);
        assertThat(creditAvail).isEqualTo(V1_REWARD);
        assertThat(creditRevenue).isEqualTo(V1_FEE);

        // Exact idempotent replay -> 200 OK, zero extra journal/reward/current_responses
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/approve")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(approveBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decisionJournalId").value(journalId));
        Integer approveJournals = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_journals WHERE event_type = 'SUBMISSION_APPROVE'", Integer.class);
        assertThat(approveJournals).isEqualTo(1);

        // Same key with different payload -> 409 IDEMPOTENCY_CONFLICT
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/approve")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewNote\":\"Different note\",\"idempotencyKey\":\"apr-key-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        // Different key -> 409 SUBMISSION_ALREADY_REVIEWED
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/reject")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"OTHER\",\"reason\":\"Attempting reject after approve\",\"idempotencyKey\":\"rej-after-apr\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SUBMISSION_ALREADY_REVIEWED"));

        // Student history shows APPROVED + wallet summary + zero secret leak
        MvcResult historyRes = mvc.perform(get("/api/submissions/me").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.walletAvailableVnd").value(V1_REWARD))
                .andExpect(jsonPath("$.data.walletPendingVnd").value(0L))
                .andExpect(jsonPath("$.data.walletTotalEarnedVnd").value(V1_REWARD))
                .andExpect(jsonPath("$.data.page.items[0].status").value("APPROVED"))
                .andReturn();
        assertThat(historyRes.getResponse().getContentAsString()).doesNotContain(SECRET_CODE);

        assertGlobalLedgerBalanced();
        assertNoSecretLeakInAuditLogs();
    }

    @Test
    void ownerRejectPostsJrWithZeroRewardOrFeeRetainsSlotAndSetsThreeBusinessDayAppealDeadline() throws Exception {
        provisionAdmin(ADMIN_EMAIL, "S403 Admin", testAdminCredential);
        Cookie adminSession = enrollAdminMfa(loginAdminStep1(ADMIN_EMAIL, testAdminCredential));
        Cookie creatorSession = loginStudent("s403-creator2@example.invalid", "Creator Two");
        Cookie studentSession = loginStudent("s403-student2@example.invalid", "Student Two");
        Cookie xsrf = fetchCsrfCookie();

        User creator = userRepository.findByEmail("s403-creator2@example.invalid").orElseThrow();
        User student = userRepository.findByEmail("s403-student2@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        long surveyId = createAndApproveSurvey(xsrf, creatorSession, adminSession, "S403 Reject Flow");
        long submissionId = startAndSubmitAttempt(xsrf, studentSession, surveyId, false);

        // Validation guards (400): short reason, emoji code-point length (< 10 code points), invalid reasonCode
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/reject")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"OTHER\",\"reason\":\"too short\",\"idempotencyKey\":\"rej-bad\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REJECTION_REASON"));
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/reject")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"OTHER\",\"reason\":\"😀😀😀😀😀\",\"idempotencyKey\":\"rej-emoji\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REJECTION_REASON"));
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/reject")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"BOGUS\",\"reason\":\"Valid length reason explanation\",\"idempotencyKey\":\"rej-bad2\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REJECTION_REASON_CODE"));

        // Valid reject -> JR posting
        String rejectBody = "{\"reasonCode\":\"MISSING_EXTERNAL_RESPONSE\",\"reason\":\"Khong tim thay ma luot lam trong bang phan hoi form ngoai.\",\"idempotencyKey\":\"rej-key-1\"}";
        MvcResult rejectRes = mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/reject")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rejectBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectionReasonCode").value("MISSING_EXTERNAL_RESPONSE"))
                .andReturn();
        JsonNode rejData = objectMapper.readTree(rejectRes.getResponse().getContentAsString()).at("/data");
        long journalId = rejData.at("/decisionJournalId").asLong();
        Instant noticeAt = Instant.parse(rejData.at("/rejectionNoticeAt").asText());
        Instant appealDeadline = Instant.parse(rejData.at("/appealDeadlineAt").asText());
        assertThat(appealDeadline).isEqualTo(expectedBusinessDaysLaterVn(noticeAt, 3));

        // Zero student reward, zero platform revenue, creator available unchanged, hold still ACTIVE
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, student.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, student.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT total_earned FROM wallets WHERE user_id = ?", Long.class, student.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(SEED_CREDIT - HOLD_TOTAL);
        assertThat(jdbc.queryForObject("SELECT status FROM wallet_holds WHERE survey_id = ?", String.class, surveyId))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE account_code = 'platform_revenue' AND direction = 'CREDIT'",
                Long.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE journal_id = ? AND account_code = 'rejection_reserve' AND direction = 'CREDIT'",
                Long.class, journalId)).isEqualTo(V1_PRICE);

        // Slot stays occupied during appeal window (survey detail shows 1 occupied / 9 remaining)
        mvc.perform(get("/api/surveys/" + surveyId).cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.remainingSlots").value(TARGET_N - 1));

        // Replay returns 200 without creating a second journal
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/reject")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rejectBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decisionJournalId").value(journalId));
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_journals WHERE event_type = 'SUBMISSION_REJECT'", Integer.class)).isEqualTo(1);

        // Subsequent approve attempt blocked
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + submissionId + "/approve")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"apr-after-rej\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SUBMISSION_ALREADY_REVIEWED"));

        // Student sees rejection reason & appeal deadline in history
        mvc.perform(get("/api/submissions/me").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.walletAvailableVnd").value(0L))
                .andExpect(jsonPath("$.data.walletPendingVnd").value(0L))
                .andExpect(jsonPath("$.data.page.items[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.data.page.items[0].appealDeadlineAt").isNotEmpty());

        assertGlobalLedgerBalanced();
        assertNoSecretLeakInAuditLogs();
    }

    @Test
    void manualReviewRequiresIndependentMfaAdminAndBlocksOwnerAndConflictOfInterest() throws Exception {
        provisionAdmin(ADMIN_EMAIL, "Independent Admin", testAdminCredential);
        provisionAdmin(CONFLICT_ADMIN_EMAIL, "Conflict Admin", testConflictAdminCredential);
        Cookie indepAdminPending = loginAdminStep1(ADMIN_EMAIL, testAdminCredential);
        Cookie indepAdmin = enrollAdminMfa(indepAdminPending);
        Cookie conflictAdmin = enrollAdminMfa(loginAdminStep1(CONFLICT_ADMIN_EMAIL, testConflictAdminCredential));
        Cookie studentFastA = loginStudent("s403-fast-a@example.invalid", "Fast Student A");
        Cookie studentFastB = loginStudent("s403-fast-b@example.invalid", "Fast Student B");
        Cookie studentNormal = loginStudent("s403-normal@example.invalid", "Normal Student");
        Cookie xsrf = fetchCsrfCookie();

        User conflictAdminUser = userRepository.findByEmail(CONFLICT_ADMIN_EMAIL).orElseThrow();
        User fastAUser = userRepository.findByEmail("s403-fast-a@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, indepAdmin, conflictAdminUser.getId(), SEED_CREDIT);

        // Survey created by conflictAdminUser so they hit ADMIN_CONFLICT_OF_INTEREST
        long surveyId = createAndApproveSurvey(xsrf, conflictAdmin, indepAdmin, "S403 Manual Review");
        long fastSubA = startAndSubmitAttempt(xsrf, studentFastA, surveyId, true);
        long fastSubB = startAndSubmitAttempt(xsrf, studentFastB, surveyId, true);
        long normalSub = startAndSubmitAttempt(xsrf, studentNormal, surveyId, false);

        // Owner cannot approve/reject MANUAL_REVIEW
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + fastSubA + "/approve")
                        .cookie(xsrf, conflictAdmin)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"owner-manual-apr\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MANUAL_REVIEW_ADMIN_ONLY"));
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + fastSubA + "/reject")
                        .cookie(xsrf, conflictAdmin)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"SUSPECTED_FRAUD\",\"reason\":\"Owner trying to reject manual review\",\"idempotencyKey\":\"owner-manual-rej\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MANUAL_REVIEW_ADMIN_ONLY"));

        // Conflict admin cannot use /api/admin/submissions/{id}/approve either
        mvc.perform(post("/api/admin/submissions/" + fastSubA + "/approve")
                        .cookie(xsrf, conflictAdmin)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"conflict-try\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ADMIN_CONFLICT_OF_INTEREST"));

        // Unverified MFA admin gets 403 MFA_REQUIRED
        Cookie freshPending = loginAdminStep1(ADMIN_EMAIL, testAdminCredential);
        mvc.perform(get("/api/admin/submissions").cookie(freshPending))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        // Admin queue rejects normal PENDING submission
        mvc.perform(post("/api/admin/submissions/" + normalSub + "/approve")
                        .cookie(xsrf, indepAdmin)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"adm-on-pending\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SUBMISSION_NOT_IN_MANUAL_REVIEW"));

        // Independent admin lists MANUAL_REVIEW queue (2 items)
        mvc.perform(get("/api/admin/submissions").cookie(indepAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2));

        // Independent admin approves fastSubA (JA) and rejects fastSubB (JR)
        mvc.perform(post("/api/admin/submissions/" + fastSubA + "/approve")
                        .cookie(xsrf, indepAdmin)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewNote\":\"Verified response exists on external sheet\",\"idempotencyKey\":\"adm-apr-a\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.reviewerRole").value("ADMIN"));

        // Same admin reusing same idempotencyKey on a DIFFERENT submission -> 409 IDEMPOTENCY_CONFLICT (M-01)
        mvc.perform(post("/api/admin/submissions/" + fastSubB + "/approve")
                        .cookie(xsrf, indepAdmin)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewNote\":\"Reusing key on B\",\"idempotencyKey\":\"adm-apr-a\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        // Second independent admin replaying first admin's idempotencyKey -> 409 IDEMPOTENCY_CONFLICT (m-01)
        String thirdAdminEmail = "s403-indep2@example.invalid";
        String thirdAdminPass = "TestOnly-" + UUID.randomUUID();
        provisionAdmin(thirdAdminEmail, "Second Independent Admin", thirdAdminPass);
        Cookie indepAdmin2 = enrollAdminMfa(loginAdminStep1(thirdAdminEmail, thirdAdminPass));
        mvc.perform(post("/api/admin/submissions/" + fastSubA + "/approve")
                        .cookie(xsrf, indepAdmin2)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewNote\":\"Verified response exists on external sheet\",\"idempotencyKey\":\"adm-apr-a\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        mvc.perform(post("/api/admin/submissions/" + fastSubB + "/reject")
                        .cookie(xsrf, indepAdmin)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"FAILED_ATTENTION_CHECK\",\"reason\":\"Phan hoi qua nhanh va khong dat cau hoi kiem tra chu y.\",\"idempotencyKey\":\"adm-rej-b\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.reviewerRole").value("ADMIN"));

        // LIKE wildcard search must be escaped and return 0 false matches (m-02)
        mvc.perform(get("/api/admin/submissions")
                        .param("status", "ALL")
                        .param("search", "%_")
                        .cookie(indepAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, fastAUser.getId()))
                .isEqualTo(V1_REWARD);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action IN ('SUBMISSION_MANUAL_APPROVED', 'SUBMISSION_MANUAL_REJECTED')", Integer.class))
                .isEqualTo(2);

        assertGlobalLedgerBalanced();
        assertNoSecretLeakInAuditLogs();
    }

    @Test
    void freshStudentWithoutWalletRowCanReadSubmissionsMeInReadOnlyTransaction() throws Exception {
        // B-01 regression: newly logged-in student has NO row in wallets table yet
        Cookie freshStudentSession = loginStudent("s403-fresh@example.invalid", "Fresh Student");
        User freshStudent = userRepository.findByEmail("s403-fresh@example.invalid").orElseThrow();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wallets WHERE user_id = ?", Integer.class, freshStudent.getId()))
                .isZero();

        mvc.perform(get("/api/submissions/me").cookie(freshStudentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.walletAvailableVnd").value(0L))
                .andExpect(jsonPath("$.data.walletPendingVnd").value(0L))
                .andExpect(jsonPath("$.data.walletTotalEarnedVnd").value(0L))
                .andExpect(jsonPath("$.data.page.totalElements").value(0));

        // Still no wallet row inserted as a side effect of GET /api/submissions/me
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wallets WHERE user_id = ?", Integer.class, freshStudent.getId()))
                .isZero();
    }

    @Test
    void appealDeadlineSkipsVietnamWeekendsDeterministically() {
        // Fixed clock: Friday 2027-01-01 10:00 +07:00 -> +3 business days = Wednesday 2027-01-06 10:00 +07:00
        Instant fridayNotice = ZonedDateTime.of(2027, 1, 1, 10, 0, 0, 0, VN_ZONE).toInstant();
        Instant expectedWednesday = ZonedDateTime.of(2027, 1, 6, 10, 0, 0, 0, VN_ZONE).toInstant();
        assertThat(SubmissionReviewService.computeAppealDeadlineVn(fridayNotice, 3)).isEqualTo(expectedWednesday);

        Instant saturdayNotice = ZonedDateTime.of(2027, 1, 2, 10, 0, 0, 0, VN_ZONE).toInstant();
        assertThat(SubmissionReviewService.computeAppealDeadlineVn(saturdayNotice, 3)).isEqualTo(expectedWednesday);

        Instant sundayNotice = ZonedDateTime.of(2027, 1, 3, 10, 0, 0, 0, VN_ZONE).toInstant();
        assertThat(SubmissionReviewService.computeAppealDeadlineVn(sundayNotice, 3)).isEqualTo(expectedWednesday);
    }
}
