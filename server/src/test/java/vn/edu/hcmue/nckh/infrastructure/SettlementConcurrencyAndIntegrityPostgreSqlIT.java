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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S4-04 PostgreSQL 16 integration tests covering:
 * - Mid-transaction fault injection & 100% atomic rollback + safe retry with same idempotencyKey
 * - Multi-threaded races: 6-way approve, approve vs reject, 4-way same-key replay,
 *   cross-survey same-key concurrent race (r2-m01), and approve + startAttempt deadlock freedom
 * - V17 DB-level partial unique index uk_ledger_journals_submission_final_decision
 * - Pending reward cannot be withdrawn until approved (30,000 VND threshold) + separated dual-role buckets
 * - Read-only GET /api/admin/ledger/reconciliation matching across journals, wallets, and active holds
 * - r2-m05 regression guards: cross-survey IDOR, >200 search / backslash escape,
 *   overdue unswept ATT_STARTED hold retention, and research_groups.owner_user_id conflict-of-interest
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
class SettlementConcurrencyAndIntegrityPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "s404-admin@example.invalid";
    private static final String GROUP_ADMIN_EMAIL = "s404-group-admin@example.invalid";
    private static final String VALID_PURPOSE = "Nghien cuu settlement nguyen tu va doi soat so cai S4-04.";
    private static final String VALID_CONSENT = "Nguoi tham gia tu nguyen va duoc bao mat thong tin theo muc dich NCKH.";
    private static final String FORM_MARKER = "S404-FORM-CODE";

    // Independent expected values from V7 pricing v1 (S tier: P=5,000, R=3,000, F=2,000, N=10 => HOLD=50,000)
    private static final long V1_PRICE = 5_000L;
    private static final long V1_REWARD = 3_000L;
    private static final long V1_FEE = 2_000L;
    private static final int TARGET_N = 10;
    private static final long HOLD_TOTAL = 50_000L;
    private static final long SEED_CREDIT = 1_000_000L;

    private final String testAdminCredential = "TestOnly-" + UUID.randomUUID();
    private final String testGroupAdminCredential = "TestOnly-" + UUID.randomUUID();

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

    private Cookie loginAdminMfa(String email, String rawPassword) throws Exception {
        Cookie xsrf = fetchCsrfCookie();
        MvcResult loginRes = mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + rawPassword + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie pending = loginRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(pending).isNotNull();

        MvcResult setupRes = mvc.perform(post("/api/admin/mfa/setup")
                        .cookie(xsrf, pending)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andReturn();
        String base32Secret = objectMapper.readTree(setupRes.getResponse().getContentAsString())
                .at("/data/base32Secret").asText();
        long dbEpoch = jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM clock_timestamp())::bigint", Long.class);
        String code = totpCryptoService.computeTotpCode(base32Secret, Math.floorDiv(dbEpoch, 30L));

        MvcResult confirmRes = mvc.perform(post("/api/admin/mfa/confirm")
                        .cookie(xsrf, pending)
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
                                  "reason": "Seed credit for S4-04 IT",
                                  "idempotencyKey": "s404-seed-%s"
                                }
                                """.formatted(userId, amountVnd, UUID.randomUUID())))
                .andExpect(status().isOk());
    }

    private long createAndApproveSurvey(
            Cookie xsrf,
            Cookie creatorSession,
            Cookie adminSession,
            String title,
            Long researchGroupId
    ) throws Exception {
        String groupJson = researchGroupId == null ? "" : "\"researchGroupId\": " + researchGroupId + ",";
        MvcResult createRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  %s
                                  "title": "%s",
                                  "description": "Mo ta khao sat S4-04",
                                  "researchPurpose": "%s",
                                  "consentText": "%s",
                                  "externalFormUrl": "https://forms.example.invalid/%s",
                                  "durationMinutes": 5,
                                  "targetResponses": %d,
                                  "deadlineAt": "%s",
                                  "secretCompletionCode": "%s"
                                }
                                """.formatted(
                                groupJson,
                                title,
                                VALID_PURPOSE,
                                VALID_CONSENT,
                                UUID.randomUUID().toString().substring(0, 8),
                                TARGET_N,
                                Instant.now().plus(Duration.ofDays(3)),
                                FORM_MARKER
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
                        .content("{\"idempotencyKey\":\"approve-" + UUID.randomUUID() + "\",\"note\":\"Approved for S4-04\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        return surveyId;
    }

    private long startAttempt(Cookie xsrf, Cookie studentSession, long surveyId) throws Exception {
        MvcResult startRes = mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"start-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(startRes.getResponse().getContentAsString()).at("/data/attemptId").asLong();
    }

    private long startAndSubmitAttempt(Cookie xsrf, Cookie studentSession, long surveyId, boolean tooFast) throws Exception {
        long attemptId = startAttempt(xsrf, studentSession, surveyId);
        if (!tooFast) {
            jdbc.update("UPDATE attempts SET started_at = started_at - INTERVAL '180 seconds' WHERE id = ?", attemptId);
        }
        MvcResult submitRes = mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + attemptId + "/submit")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"completionCode\":\"" + FORM_MARKER + "\",\"idempotencyKey\":\"sub-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(submitRes.getResponse().getContentAsString()).at("/data/submissionId").asLong();
    }

    private JsonNode assertReconciliationHealthy(Cookie adminSession) throws Exception {
        MvcResult res = mvc.perform(get("/api/admin/ledger/reconciliation").cookie(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.balanced").value(true))
                .andExpect(jsonPath("$.data.unbalancedJournalCount").value(0))
                .andExpect(jsonPath("$.data.walletAvailableMatches").value(true))
                .andExpect(jsonPath("$.data.walletPendingMatches").value(true))
                .andExpect(jsonPath("$.data.holdRemainingMatches").value(true))
                .andExpect(jsonPath("$.data.allInvariantsMatch").value(true))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).at("/data");
    }

    @Test
    void midTransactionFailureRollsBackSubmissionSurveyWalletAndLedgerAtomically() throws Exception {
        provisionAdmin(ADMIN_EMAIL, "S404 Admin", testAdminCredential);
        Cookie adminSession = loginAdminMfa(ADMIN_EMAIL, testAdminCredential);
        Cookie creatorSession = loginStudent("s404-fault-creator@example.invalid", "Fault Creator");
        Cookie studentSession = loginStudent("s404-fault-student@example.invalid", "Fault Student");
        Cookie xsrf = fetchCsrfCookie();

        User creator = userRepository.findByEmail("s404-fault-creator@example.invalid").orElseThrow();
        User student = userRepository.findByEmail("s404-fault-student@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        long surveyId = createAndApproveSurvey(xsrf, creatorSession, adminSession, "S404 Fault Rollback", null);
        long subId = startAndSubmitAttempt(xsrf, studentSession, surveyId, false);

        // Inject fault right after CAS submission update, survey counter bump, and JA ledger insert
        doThrow(new RuntimeException("Simulated mid-tx audit failure"))
                .when(auditLogService)
                .record(eq("SUBMISSION_APPROVED"), any(), any(), anyString(), any(), anyString());

        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + subId + "/approve")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewNote\":\"First try hits fault\",\"idempotencyKey\":\"fault-key-1\"}"))
                .andExpect(status().isInternalServerError());

        // Everything must be 100% rolled back
        assertThat(jdbc.queryForObject("SELECT status FROM submissions WHERE id = ?", String.class, subId))
                .isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT decision_journal_id FROM submissions WHERE id = ?", Long.class, subId))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT current_responses FROM surveys WHERE id = ?", Integer.class, surveyId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, student.getId()))
                .isEqualTo(V1_REWARD);
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, student.getId()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals WHERE event_type = 'SUBMISSION_APPROVE'", Integer.class))
                .isZero();
        assertReconciliationHealthy(adminSession);

        // Clear fault and retry with the EXACT same idempotencyKey -> succeeds once
        reset(auditLogService);
        mvc.perform(post("/api/surveys/" + surveyId + "/submissions/" + subId + "/approve")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reviewNote\":\"First try hits fault\",\"idempotencyKey\":\"fault-key-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals WHERE submission_id = ? AND event_type = 'SUBMISSION_APPROVE'", Integer.class, subId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, student.getId()))
                .isEqualTo(V1_REWARD);

        // V17 engine-level uniqueness prevents a second final decision journal (even a reject) for same submission_id
        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO ledger_journals (
                    book_code, currency_code, event_type, reference_code, submission_id, description, created_at
                ) VALUES ('SIMULATED', 'VND', 'SUBMISSION_REJECT', ?, ?, 'Duplicate decision test', clock_timestamp())
                """,
                "DUP-" + UUID.randomUUID().toString().substring(0, 12),
                subId
        )).isInstanceOf(DuplicateKeyException.class);

        assertReconciliationHealthy(adminSession);
    }

    @Test
    void concurrentApproveRejectReplayAndCrossSurveyKeyRacePreserveExactLedgerInvariants() throws Exception {
        provisionAdmin(ADMIN_EMAIL, "S404 Admin", testAdminCredential);
        Cookie adminSession = loginAdminMfa(ADMIN_EMAIL, testAdminCredential);
        Cookie creatorSession = loginStudent("s404-race-creator@example.invalid", "Race Creator");
        Cookie student1 = loginStudent("s404-race-s1@example.invalid", "Race S1");
        Cookie student2 = loginStudent("s404-race-s2@example.invalid", "Race S2");
        Cookie student3 = loginStudent("s404-race-s3@example.invalid", "Race S3");
        Cookie student4 = loginStudent("s404-race-s4@example.invalid", "Race S4");
        Cookie student5 = loginStudent("s404-race-s5@example.invalid", "Race S5");
        Cookie student6 = loginStudent("s404-race-s6@example.invalid", "Race S6");
        Cookie xsrf = fetchCsrfCookie();

        User creator = userRepository.findByEmail("s404-race-creator@example.invalid").orElseThrow();
        User s1User = userRepository.findByEmail("s404-race-s1@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        long surveyA = createAndApproveSurvey(xsrf, creatorSession, adminSession, "S404 Race Survey A", null);
        long surveyB = createAndApproveSurvey(xsrf, creatorSession, adminSession, "S404 Race Survey B", null);

        long sub6Way = startAndSubmitAttempt(xsrf, student1, surveyA, false);
        long subAprVsRej = startAndSubmitAttempt(xsrf, student2, surveyA, false);
        long subReplay = startAndSubmitAttempt(xsrf, student3, surveyA, false);
        long subCrossA = startAndSubmitAttempt(xsrf, student4, surveyA, false);
        long subCrossB = startAndSubmitAttempt(xsrf, student5, surveyB, false);

        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            // 1. 6-way concurrent approve with distinct keys -> exactly 1x 200, 5x 409 SUBMISSION_ALREADY_REVIEWED
            List<Integer> sixStatuses = runConcurrent(pool, 6, idx -> mvc.perform(
                    post("/api/surveys/" + surveyA + "/submissions/" + sub6Way + "/approve")
                            .cookie(xsrf, creatorSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"idempotencyKey\":\"six-" + idx + "-" + UUID.randomUUID() + "\"}"))
                    .andReturn().getResponse().getStatus());
            assertThat(sixStatuses.stream().filter(s -> s == 200).count()).isEqualTo(1);
            assertThat(sixStatuses.stream().filter(s -> s == 409).count()).isEqualTo(5);
            assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, s1User.getId()))
                    .isEqualTo(V1_REWARD);

            // 2. Concurrent approve vs reject on same submission -> 1x 200, 1x 409, zero 500
            List<Integer> avrStatuses = runConcurrent(pool, 2, idx -> {
                if (idx == 0) {
                    return mvc.perform(post("/api/surveys/" + surveyA + "/submissions/" + subAprVsRej + "/approve")
                                    .cookie(xsrf, creatorSession)
                                    .header("X-XSRF-TOKEN", xsrf.getValue())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"avr-apr\"}"))
                            .andReturn().getResponse().getStatus();
                }
                return mvc.perform(post("/api/surveys/" + surveyA + "/submissions/" + subAprVsRej + "/reject")
                                .cookie(xsrf, creatorSession)
                                .header("X-XSRF-TOKEN", xsrf.getValue())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reasonCode\":\"OTHER\",\"reason\":\"Race rejection test explanation\",\"idempotencyKey\":\"avr-rej\"}"))
                        .andReturn().getResponse().getStatus();
            });
            assertThat(avrStatuses.stream().filter(s -> s == 200).count()).isEqualTo(1);
            assertThat(avrStatuses.stream().filter(s -> s == 409).count()).isEqualTo(1);

            // 3. 4-way identical idempotencyKey replay -> all 4 return 200 with exact same decisionJournalId
            List<Long> replayJournals = runConcurrent(pool, 4, idx -> {
                MvcResult res = mvc.perform(post("/api/surveys/" + surveyA + "/submissions/" + subReplay + "/approve")
                                .cookie(xsrf, creatorSession)
                                .header("X-XSRF-TOKEN", xsrf.getValue())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reviewNote\":\"Same replay\",\"idempotencyKey\":\"replay-4way\"}"))
                        .andReturn();
                assertThat(res.getResponse().getStatus()).isEqualTo(200);
                return objectMapper.readTree(res.getResponse().getContentAsString()).at("/data/decisionJournalId").asLong();
            });
            assertThat(replayJournals).hasSize(4);
            assertThat(replayJournals.stream().distinct().count()).isEqualTo(1);

            // 4. Cross-survey same-key concurrent race (r2-m01) -> 1x 200, 1x 409 IDEMPOTENCY_CONFLICT (zero 500)
            List<String> crossResults = runConcurrent(pool, 2, idx -> {
                long sId = idx == 0 ? surveyA : surveyB;
                long subId = idx == 0 ? subCrossA : subCrossB;
                MvcResult res = mvc.perform(post("/api/surveys/" + sId + "/submissions/" + subId + "/approve")
                                .cookie(xsrf, creatorSession)
                                .header("X-XSRF-TOKEN", xsrf.getValue())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"idempotencyKey\":\"cross-survey-key\"}"))
                        .andReturn();
                int st = res.getResponse().getStatus();
                String code = st == 200 ? "OK" : objectMapper.readTree(res.getResponse().getContentAsString()).at("/errorCode").asText();
                return st + ":" + code;
            });
            assertThat(crossResults).containsExactlyInAnyOrder("200:OK", "409:IDEMPOTENCY_CONFLICT");

            // 5. Concurrent approve (remaining cross loser) + new student startAttempt on same survey -> zero deadlock
            long loserSurvey = crossResults.get(0).equals("200:OK") ? surveyB : surveyA;
            long loserSub = crossResults.get(0).equals("200:OK") ? subCrossB : subCrossA;
            List<Integer> mixedStatuses = runConcurrent(pool, 2, idx -> {
                if (idx == 0) {
                    return mvc.perform(post("/api/surveys/" + loserSurvey + "/submissions/" + loserSub + "/approve")
                                    .cookie(xsrf, creatorSession)
                                    .header("X-XSRF-TOKEN", xsrf.getValue())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"loser-retry-" + UUID.randomUUID() + "\"}"))
                            .andReturn().getResponse().getStatus();
                }
                return mvc.perform(post("/api/surveys/" + loserSurvey + "/attempts/start")
                                .cookie(xsrf, student6)
                                .header("X-XSRF-TOKEN", xsrf.getValue())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"idempotencyKey\":\"start-concurrent-" + UUID.randomUUID() + "\"}"))
                        .andReturn().getResponse().getStatus();
            });
            assertThat(mixedStatuses).containsExactly(200, 200);
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }

        JsonNode recon = assertReconciliationHealthy(adminSession);
        assertThat(recon.at("/accountNetBalancesVnd/platform_revenue").asLong())
                .isEqualTo(
                        jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals WHERE event_type = 'SUBMISSION_APPROVE'", Long.class) * V1_FEE
                );
    }

    @Test
    void pendingRewardsCannotBeWithdrawnUntilApprovedAndDualRoleBucketsStaySeparated() throws Exception {
        provisionAdmin(ADMIN_EMAIL, "S404 Admin", testAdminCredential);
        Cookie adminSession = loginAdminMfa(ADMIN_EMAIL, testAdminCredential);
        Cookie creatorSession = loginStudent("s404-wd-creator@example.invalid", "WD Creator");
        Cookie dualUserSession = loginStudent("s404-dual@example.invalid", "Dual Role Student");
        Cookie xsrf = fetchCsrfCookie();

        User creator = userRepository.findByEmail("s404-wd-creator@example.invalid").orElseThrow();
        User dualUser = userRepository.findByEmail("s404-dual@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);
        seedSimulatedCredit(xsrf, adminSession, dualUser.getId(), 100_000L);

        // Dual-role user also holds their own survey budget (50,000 VND creator escrow)
        createAndApproveSurvey(xsrf, dualUserSession, adminSession, "Dual Role Own Survey", null);

        // Dual-role user participates in 10 other surveys -> 10 * 3,000 = 30,000 VND student_pending
        List<long[]> surveySubs = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            long sId = createAndApproveSurvey(xsrf, creatorSession, adminSession, "WD Survey " + i, null);
            long subId = startAndSubmitAttempt(xsrf, dualUserSession, sId, false);
            surveySubs.add(new long[] { sId, subId });
        }

        // Verify separated buckets on BOTH /api/wallet/me and /api/submissions/me
        mvc.perform(get("/api/wallet/me").cookie(dualUserSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.availableBalance").value(50_000L))
                .andExpect(jsonPath("$.data.pendingBalance").value(80_000L))
                .andExpect(jsonPath("$.data.studentPendingRewardVnd").value(30_000L))
                .andExpect(jsonPath("$.data.studentWithdrawingVnd").value(0L))
                .andExpect(jsonPath("$.data.creatorSurveyEscrowVnd").value(HOLD_TOTAL));

        mvc.perform(get("/api/submissions/me").cookie(dualUserSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.studentPendingRewardVnd").value(30_000L))
                .andExpect(jsonPath("$.data.studentWithdrawingVnd").value(0L))
                .andExpect(jsonPath("$.data.creatorSurveyEscrowVnd").value(HOLD_TOTAL));

        // Attempt withdrawing 80,000 VND (trying to dip into the 30,000 VND pending reward) -> BLOCKED 400
        mvc.perform(post("/api/wallet/" + dualUser.getId() + "/withdraw")
                        .cookie(xsrf, dualUserSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountVnd\":80000,\"bankInfo\":\"TEST-BANK-1234\",\"idempotencyKey\":\"wd-blocked-pending\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_BALANCE"));

        // Approve all 10 submissions -> 30,000 moves from student_pending to available_balance
        for (long[] pair : surveySubs) {
            mvc.perform(post("/api/surveys/" + pair[0] + "/submissions/" + pair[1] + "/approve")
                            .cookie(xsrf, creatorSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"idempotencyKey\":\"apr-wd-" + pair[1] + "\"}"))
                    .andExpect(status().isOk());
        }

        // Now withdrawing 30,000 VND succeeds
        mvc.perform(post("/api/wallet/" + dualUser.getId() + "/withdraw")
                        .cookie(xsrf, dualUserSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountVnd\":30000,\"bankInfo\":\"TEST-BANK-1234\",\"idempotencyKey\":\"wd-ok-after-approve\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.availableBalance").value(50_000L))
                .andExpect(jsonPath("$.data.studentPendingRewardVnd").value(0L))
                .andExpect(jsonPath("$.data.studentWithdrawingVnd").value(30_000L))
                .andExpect(jsonPath("$.data.creatorSurveyEscrowVnd").value(HOLD_TOTAL));

        JsonNode recon = assertReconciliationHealthy(adminSession);
        assertThat(recon.at("/accountNetBalancesVnd/platform_revenue").asLong()).isEqualTo(20_000L);
    }

    @Test
    void regressionGuardsForCrossSurveyIdorOverdueHoldAndGroupOwnerConflict() throws Exception {
        provisionAdmin(ADMIN_EMAIL, "S404 Admin", testAdminCredential);
        User groupAdmin = provisionAdmin(GROUP_ADMIN_EMAIL, "Group Owner Admin", testGroupAdminCredential);
        Cookie adminSession = loginAdminMfa(ADMIN_EMAIL, testAdminCredential);
        Cookie groupAdminSession = loginAdminMfa(GROUP_ADMIN_EMAIL, testGroupAdminCredential);
        Cookie creatorSession = loginStudent("s404-reg-creator@example.invalid", "Reg Creator");
        Cookie studentA = loginStudent("s404-reg-sa@example.invalid", "Reg SA");
        Cookie studentB = loginStudent("s404-reg-sb@example.invalid", "Reg SB");
        Cookie xsrf = fetchCsrfCookie();

        User creator = userRepository.findByEmail("s404-reg-creator@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        // Create research group owned by creator so survey creation succeeds, then transfer ownership to groupAdmin
        Long groupId = jdbc.queryForObject(
                "INSERT INTO research_groups (owner_user_id, name) VALUES (?, 'S404 Conflict Group') RETURNING id",
                Long.class,
                creator.getId()
        );
        long surveyA = createAndApproveSurvey(xsrf, creatorSession, adminSession, "Reg Survey A", groupId);
        jdbc.update("UPDATE research_groups SET owner_user_id = ? WHERE id = ?", groupAdmin.getId(), groupId);
        long surveyB = createAndApproveSurvey(xsrf, creatorSession, adminSession, "Reg Survey B", null);

        long subFromB = startAndSubmitAttempt(xsrf, studentA, surveyB, false);
        long fastSubA = startAndSubmitAttempt(xsrf, studentA, surveyA, true);

        // Cross-survey IDOR -> 404
        mvc.perform(post("/api/surveys/" + surveyA + "/submissions/" + subFromB + "/approve")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"idor-cross-survey\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SUBMISSION_NOT_FOUND"));

        // search > 200 chars -> 400 INVALID_SEARCH; literal backslash escaped cleanly
        mvc.perform(get("/api/admin/submissions").param("status", "ALL").param("search", "a".repeat(201)).cookie(adminSession))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_SEARCH"));
        mvc.perform(get("/api/admin/submissions").param("status", "ALL").param("search", "\\").cookie(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));

        // Admin owning the survey's research group -> 403 ADMIN_CONFLICT_OF_INTEREST
        mvc.perform(post("/api/admin/submissions/" + fastSubA + "/approve")
                        .cookie(xsrf, groupAdminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"group-owner-conflict\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ADMIN_CONFLICT_OF_INTEREST"));

        // M-03: drain wallet_holds.remaining_vnd to 0L (9 submitted + 1 overdue ATT_STARTED on TARGET_N=10 survey),
        // then approve the 9th submission and assert BOTH remaining_vnd == 0L AND status == 'ACTIVE'
        long surveyOverdue = createAndApproveSurvey(xsrf, creatorSession, adminSession, "Reg Overdue Drain", null);
        List<Long> overdueSubs = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            Cookie sSession = loginStudent("s404-drain-" + i + "@example.invalid", "Drain Student " + i);
            overdueSubs.add(startAndSubmitAttempt(xsrf, sSession, surveyOverdue, false));
        }
        long overdueAttemptId = startAttempt(xsrf, studentB, surveyOverdue);
        jdbc.update(
                "UPDATE attempts SET started_at = clock_timestamp() - INTERVAL '30 minutes', expires_at = clock_timestamp() - INTERVAL '5 minutes' WHERE id = ?",
                overdueAttemptId
        );
        for (Long sid : overdueSubs) {
            mvc.perform(post("/api/surveys/" + surveyOverdue + "/submissions/" + sid + "/approve")
                            .cookie(xsrf, creatorSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"idempotencyKey\":\"drain-apr-" + sid + "\"}"))
                    .andExpect(status().isOk());
        }
        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE survey_id = ?", Long.class, surveyOverdue))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM wallet_holds WHERE survey_id = ?", String.class, surveyOverdue))
                .isEqualTo("ACTIVE");

        assertReconciliationHealthy(adminSession);
    }

    @Test
    void concurrentFirstTimeWalletMeReadsSucceedAtRepeatableReadWithoutInsertingWalletRow() throws Exception {
        String email = "s404-first-read@example.invalid";
        Cookie studentSession = loginStudent(email, "First Read Student");
        User student = userRepository.findByEmail(email).orElseThrow();

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM wallets WHERE user_id = ?",
                Long.class,
                student.getId()
        )).isZero();

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<MvcResult> results = runConcurrent(pool, 4, idx ->
                    mvc.perform(get("/api/wallet/me").cookie(studentSession))
                            .andReturn()
            );
            for (MvcResult res : results) {
                assertThat(res.getResponse().getStatus()).isEqualTo(200);
                JsonNode data = objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
                assertThat(data.path("walletId").isNull()).isTrue();
                assertThat(data.path("availableBalance").asLong()).isZero();
                assertThat(data.path("pendingBalance").asLong()).isZero();
                assertThat(data.path("studentPendingRewardVnd").asLong()).isZero();
                assertThat(data.path("studentWithdrawingVnd").asLong()).isZero();
                assertThat(data.path("creatorSurveyEscrowVnd").asLong()).isZero();
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM wallets WHERE user_id = ?",
                Long.class,
                student.getId()
        )).isZero();
    }

    @FunctionalInterface
    private interface IndexedTask<T> {
        T run(int idx) throws Exception;
    }

    private static <T> List<T> runConcurrent(ExecutorService pool, int count, IndexedTask<T> task) throws Exception {
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return task.run(idx);
            }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        List<T> results = new ArrayList<>(count);
        for (Future<T> f : futures) {
            results.add(f.get(15, TimeUnit.SECONDS));
        }
        return results;
    }
}
