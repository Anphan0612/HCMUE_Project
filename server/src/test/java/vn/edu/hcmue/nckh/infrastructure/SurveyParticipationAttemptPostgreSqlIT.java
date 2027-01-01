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
import vn.edu.hcmue.nckh.survey.AttemptExpiryService;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
 * S4-01 PostgreSQL 16 integration tests covering:
 * - Concurrent CyclicBarrier race for last slots (never exceeds quota, balanced double-entry ledger)
 * - Duplicate attempt prevention, idempotent replay, zero-IDOR ownership, creator/group self-dealing block,
 *   self-declared profile eligibility, unknown-field rejection, abandon restoring hold without quota reset
 * - 24h per-survey retry cap, concurrent cap, Vietnam calendar-day cap, deadline-too-close guard
 * - Inline & batch TTL expiry (idempotent, no double release), auth/MFA boundaries, zero secret leaks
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
class SurveyParticipationAttemptPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "s401-admin@example.invalid";
    private static final String VALID_PURPOSE = "Nghien cuu luot tham gia khao sat giu suat co TTL va chong trung.";
    private static final String VALID_CONSENT = "Nguoi tham gia tu nguyen va duoc bao mat thong tin theo muc dich NCKH.";
    private static final String SECRET_CODE = "S401-SECRET-CODE";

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
    private AttemptExpiryService attemptExpiryService;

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
        jdbc.execute("TRUNCATE TABLE attempts, participations, ledger_entries, ledger_journals, wallet_holds, transactions, submissions, surveys, wallets RESTART IDENTITY CASCADE");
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
        admin.setFullName("S401 Admin");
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
                                  "reason": "Seed credit for S4-01 IT",
                                  "idempotencyKey": "s401-seed-%s"
                                }
                                """.formatted(userId, amountVnd, UUID.randomUUID())))
                .andExpect(status().isOk());
    }

    private long createAndApproveSurvey(
            Cookie xsrf,
            Cookie creatorSession,
            Cookie adminSession,
            String title,
            String targetFaculty,
            Instant deadlineAt
    ) throws Exception {
        String facultyField = targetFaculty == null ? "" : ",\"targetFaculty\":\"" + targetFaculty + "\"";
        MvcResult createRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "%s",
                                  "description": "Mo ta khao sat S4-01",
                                  "researchPurpose": "%s",
                                  "consentText": "%s",
                                  "externalFormUrl": "https://forms.example.invalid/%s",
                                  "durationMinutes": 5,
                                  "targetResponses": %d,
                                  "deadlineAt": "%s",
                                  "secretCompletionCode": "%s"%s
                                }
                                """.formatted(
                                title,
                                VALID_PURPOSE,
                                VALID_CONSENT,
                                UUID.randomUUID().toString().substring(0, 8),
                                TARGET_N,
                                deadlineAt,
                                SECRET_CODE,
                                facultyField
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
                        .content("{\"idempotencyKey\":\"approve-" + UUID.randomUUID() + "\",\"note\":\"Approved for S4-01\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        return surveyId;
    }

    private void assertGlobalLedgerBalanced() {
        Long debit = jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE direction = 'DEBIT'", Long.class);
        Long credit = jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE direction = 'CREDIT'", Long.class);
        assertThat(debit).isEqualTo(credit);
    }

    @Test
    void concurrentStartRaceNeverExceedsQuotaAndPreservesLedgerBalance() throws Exception {
        provisionAdmin();
        Cookie adminSession = enrollAdminMfa(loginAdminStep1());
        Cookie xsrf = fetchCsrfCookie();
        Cookie creatorSession = loginStudent("race-creator@example.invalid", "Race Creator");
        User creator = userRepository.findByEmail("race-creator@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        long surveyId = createAndApproveSurvey(
                xsrf, creatorSession, adminSession,
                "Khao sat tranh 2 suat cuoi",
                null,
                Instant.now().plus(Duration.ofDays(3))
        );

        // Leave exactly 2 slots available (current_responses = 8, remaining hold = 10,000 VND)
        jdbc.update("UPDATE surveys SET current_responses = 8 WHERE id = ?", surveyId);
        Long holdId = jdbc.queryForObject("SELECT approval_hold_id FROM surveys WHERE id = ?", Long.class, surveyId);
        jdbc.update("UPDATE wallet_holds SET remaining_vnd = ? WHERE id = ?", 2L * V1_PRICE, holdId);

        List<Cookie> studentSessions = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            studentSessions.add(loginStudent("racer-" + i + "@example.invalid", "Racer " + i));
        }

        CyclicBarrier barrier = new CyclicBarrier(5);
        ExecutorService pool = Executors.newFixedThreadPool(5);
        List<Future<MvcResult>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < 5; i++) {
                final Cookie session = studentSessions.get(i);
                final int idx = i;
                futures.add(pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                                    .cookie(xsrf, session)
                                    .header("X-XSRF-TOKEN", xsrf.getValue())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"idempotencyKey\":\"race-" + idx + "\"}"))
                            .andReturn();
                }));
            }

            int okCount = 0;
            int fullCount = 0;
            for (Future<MvcResult> f : futures) {
                MvcResult result = f.get(15, TimeUnit.SECONDS);
                int status = result.getResponse().getStatus();
                if (status == 200) {
                    okCount++;
                } else if (status == 409) {
                    String errCode = objectMapper.readTree(result.getResponse().getContentAsString()).at("/errorCode").asText();
                    assertThat(errCode).isEqualTo("SURVEY_FULL");
                    fullCount++;
                } else {
                    throw new AssertionError("Unexpected status " + status + ": " + result.getResponse().getContentAsString());
                }
            }
            assertThat(okCount).isEqualTo(2);
            assertThat(fullCount).isEqualTo(3);
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attempts WHERE survey_id = ? AND state = 'ATT_STARTED'", Integer.class, surveyId))
                .isEqualTo(2);
        // Wallet hold remaining reaches 0 while staying ACTIVE so expiry/abandon can return funds cleanly
        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, holdId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM wallet_holds WHERE id = ?", String.class, holdId))
                .isEqualTo("ACTIVE");

        mvc.perform(get("/api/surveys/catalog").cookie(studentSessions.get(0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].remainingSlots").value(0));

        assertGlobalLedgerBalanced();
    }

    @Test
    void enforcesDuplicatePreventionIdempotencyAbandonWithoutQuotaResetAndEligibility() throws Exception {
        provisionAdmin();
        Cookie adminSession = enrollAdminMfa(loginAdminStep1());
        Cookie xsrf = fetchCsrfCookie();
        Cookie creatorSession = loginStudent("elig-creator@example.invalid", "Elig Creator");
        Cookie studentSession = loginStudent("elig-student@example.invalid", "Elig Student");
        Cookie otherSession = loginStudent("elig-other@example.invalid", "Elig Other");
        Cookie wrongFacultySession = loginStudent("elig-wrong@example.invalid", "Wrong Faculty");

        User creator = userRepository.findByEmail("elig-creator@example.invalid").orElseThrow();
        User student = userRepository.findByEmail("elig-student@example.invalid").orElseThrow();
        User wrongFaculty = userRepository.findByEmail("elig-wrong@example.invalid").orElseThrow();
        User other = userRepository.findByEmail("elig-other@example.invalid").orElseThrow();

        // Student has incomplete profile first -> rejected with PROFILE_INCOMPLETE_FOR_TARGETING
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);
        long surveyId = createAndApproveSurvey(
                xsrf, creatorSession, adminSession,
                "Khao sat kiem tra dieu kien doi tuong",
                "Khoa Khoa học Giáo dục",
                Instant.now().plus(Duration.ofDays(3))
        );
        Long holdId = jdbc.queryForObject("SELECT approval_hold_id FROM surveys WHERE id = ?", Long.class, surveyId);

        // Unknown field rejected
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rewardVnd\":999999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("UNSUPPORTED_FIELD"));

        // Creator cannot participate
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CREATOR_CANNOT_PARTICIPATE"));

        // Incomplete profile blocked
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PROFILE_INCOMPLETE_FOR_TARGETING"));

        // Wrong faculty blocked
        jdbc.update("UPDATE users SET faculty_name = 'Khoa Toán' WHERE id = ?", wrongFaculty.getId());
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, wrongFacultySession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TARGET_CRITERIA_NOT_MET"));

        // Set matching self-declared faculty
        jdbc.update("UPDATE users SET faculty_name = 'Khoa Khoa học Giáo dục' WHERE id IN (?, ?)", student.getId(), other.getId());

        // First start succeeds with idempotency key
        MvcResult start1 = mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"idem-first\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("ATT_STARTED"))
                .andExpect(jsonPath("$.data.sequence").value(1))
                .andExpect(jsonPath("$.data.dailyStartsUsed").value(1))
                .andExpect(jsonPath("$.data.concurrentActiveCount").value(1))
                .andExpect(jsonPath("$.data.reservedRewardVnd").value(V1_REWARD))
                .andReturn();
        JsonNode s1Node = objectMapper.readTree(start1.getResponse().getContentAsString()).at("/data");
        long attempt1Id = s1Node.get("attemptId").asLong();
        String attempt1Ref = s1Node.get("attemptRef").asText();
        assertThat(attempt1Ref).matches("^ATT-[A-Z2-7]{12}$");

        // Idempotent replay returns exact same attempt without incrementing dailyStartsUsed
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"idem-first\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attemptId").value(attempt1Id))
                .andExpect(jsonPath("$.data.attemptRef").value(attempt1Ref))
                .andExpect(jsonPath("$.data.dailyStartsUsed").value(1));

        // Duplicate start with different key blocked
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"idem-dup\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ACTIVE_ATTEMPT_ALREADY_EXISTS"));

        // Active lookup returns non-null envelope
        mvc.perform(get("/api/surveys/" + surveyId + "/attempts/active").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasActiveAttempt").value(true))
                .andExpect(jsonPath("$.data.attempt.attemptId").value(attempt1Id));

        // Non-owner cannot abandon another student's attempt
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + attempt1Id + "/abandon")
                        .cookie(xsrf, otherSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, holdId))
                .isEqualTo(HOLD_TOTAL - V1_PRICE);

        // Owner abandons -> hold restored, dailyStartsUsed retained (still 1)
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + attempt1Id + "/abandon")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("ATT_ABANDONED"))
                .andExpect(jsonPath("$.data.dailyStartsUsed").value(1))
                .andExpect(jsonPath("$.data.concurrentActiveCount").value(0));

        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, holdId))
                .isEqualTo(HOLD_TOTAL);
        assertThat(jdbc.queryForObject("SELECT release_journal_id FROM attempts WHERE id = ?", Long.class, attempt1Id))
                .isNotNull();

        // Start & abandon 2 more times -> 4th attempt in 24h hits SURVEY_RETRY_LIMIT_REACHED
        for (int seq = 2; seq <= 3; seq++) {
            MvcResult r = mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                            .cookie(xsrf, studentSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"idempotencyKey\":\"idem-seq-" + seq + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.sequence").value(seq))
                    .andExpect(jsonPath("$.data.dailyStartsUsed").value(seq))
                    .andReturn();
            long attId = objectMapper.readTree(r.getResponse().getContentAsString()).at("/data/attemptId").asLong();
            mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + attId + "/abandon")
                            .cookie(xsrf, studentSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue()))
                    .andExpect(status().isOk());
        }

        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"idem-4\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_RETRY_LIMIT_REACHED"));

        // Code-locked participation blocked
        Long participationId = jdbc.queryForObject(
                "SELECT id FROM participations WHERE survey_id = ? AND student_id = ?",
                Long.class, surveyId, student.getId()
        );
        jdbc.update("UPDATE participations SET code_locked = TRUE, code_locked_at = clock_timestamp() WHERE id = ?", participationId);
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PARTICIPATION_CODE_LOCKED"));

        // Already submitted student blocked
        jdbc.update(
                "INSERT INTO submissions (survey_id, student_id, completion_code, duration_seconds, status, submitted_at, reviewed_at) VALUES (?, ?, '[VERIFIED]', 200, 'APPROVED', clock_timestamp(), clock_timestamp())",
                surveyId, other.getId()
        );
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, otherSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ALREADY_SUBMITTED"));

        // Student history endpoint returns all 3 own attempts
        mvc.perform(get("/api/participations/me").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dailyStartsUsed").value(3))
                .andExpect(jsonPath("$.data.attempts.length()").value(3));

        assertGlobalLedgerBalanced();
    }

    @Test
    void enforcesConcurrentCapDailyLimitAndReleasesExpiredAttemptsInlineAndViaBatch() throws Exception {
        provisionAdmin();
        Cookie xsrf = fetchCsrfCookie();
        Cookie pendingAdmin = loginAdminStep1();

        // Auth & MFA boundaries BEFORE enrollAdminMfa rotates pendingAdmin
        mvc.perform(post("/api/surveys/1/attempts/start")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        mvc.perform(post("/api/surveys/1/attempts/start")
                        .cookie(xsrf, pendingAdmin)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));
        mvc.perform(get("/api/participations/me").cookie(pendingAdmin))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        Cookie adminSession = enrollAdminMfa(pendingAdmin);
        Cookie creatorSession = loginStudent("cap-creator@example.invalid", "Cap Creator");
        Cookie studentSession = loginStudent("cap-student@example.invalid", "Cap Student");
        User creator = userRepository.findByEmail("cap-creator@example.invalid").orElseThrow();
        User student = userRepository.findByEmail("cap-student@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        Instant dl = Instant.now().plus(Duration.ofDays(3));
        long s1 = createAndApproveSurvey(xsrf, creatorSession, adminSession, "Khao sat cap 1", null, dl);
        long s2 = createAndApproveSurvey(xsrf, creatorSession, adminSession, "Khao sat cap 2", null, dl);
        long s3 = createAndApproveSurvey(xsrf, creatorSession, adminSession, "Khao sat cap 3", null, dl);
        long sSoon = createAndApproveSurvey(xsrf, creatorSession, adminSession, "Khao sat sap het han", null, dl);

        // Start 2 surveys concurrently -> allowed; 3rd -> 409 MAX_CONCURRENT_ATTEMPTS_REACHED
        MvcResult a1Res = mvc.perform(post("/api/surveys/" + s1 + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andReturn();
        long att1Id = objectMapper.readTree(a1Res.getResponse().getContentAsString()).at("/data/attemptId").asLong();

        MvcResult a2Res = mvc.perform(post("/api/surveys/" + s2 + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.concurrentActiveCount").value(2))
                .andReturn();
        long att2Id = objectMapper.readTree(a2Res.getResponse().getContentAsString()).at("/data/attemptId").asLong();

        mvc.perform(post("/api/surveys/" + s3 + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MAX_CONCURRENT_ATTEMPTS_REACHED"));

        // Force att1 past TTL -> starting s3 expires att1 inline, restores hold, and succeeds
        Long hold1Id = jdbc.queryForObject("SELECT approval_hold_id FROM surveys WHERE id = ?", Long.class, s1);
        jdbc.update("UPDATE attempts SET started_at = clock_timestamp() - interval '20 minutes', expires_at = clock_timestamp() - interval '1 minute' WHERE id = ?", att1Id);

        mvc.perform(post("/api/surveys/" + s3 + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.concurrentActiveCount").value(2));

        assertThat(jdbc.queryForObject("SELECT state FROM attempts WHERE id = ?", String.class, att1Id))
                .isEqualTo("ATT_EXPIRED");
        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, hold1Id))
                .isEqualTo(HOLD_TOTAL);

        // Force att2 past TTL -> batch sweep releases exactly once (second sweep is a no-op)
        Long hold2Id = jdbc.queryForObject("SELECT approval_hold_id FROM surveys WHERE id = ?", Long.class, s2);
        jdbc.update("UPDATE attempts SET started_at = clock_timestamp() - interval '20 minutes', expires_at = clock_timestamp() - interval '1 minute' WHERE id = ?", att2Id);
        assertThat(attemptExpiryService.expireOverdueBatch(50)).isEqualTo(1);
        assertThat(attemptExpiryService.expireOverdueBatch(50)).isZero();
        assertThat(jdbc.queryForObject("SELECT state FROM attempts WHERE id = ?", String.class, att2Id))
                .isEqualTo("ATT_EXPIRED");
        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, hold2Id))
                .isEqualTo(HOLD_TOTAL);

        // Deadline too close (< 60s) -> 409 SURVEY_DEADLINE_TOO_CLOSE
        jdbc.update("UPDATE surveys SET deadline_at = ? WHERE id = ?", Timestamp.from(Instant.now().plusSeconds(30)), sSoon);
        mvc.perform(post("/api/surveys/" + sSoon + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_DEADLINE_TOO_CLOSE"));

        // Daily limit (10 starts in Asia/Ho_Chi_Minh today) -> 11th returns 429 DAILY_PARTICIPATION_LIMIT_REACHED
        Long partId = jdbc.queryForObject("SELECT id FROM participations WHERE survey_id = ? AND student_id = ?", Long.class, s1, student.getId());
        for (int seq = 10; seq < 17; seq++) {
            jdbc.update(
                    """
                    INSERT INTO attempts (
                        participation_id, survey_id, student_id, sequence, attempt_ref, state,
                        started_at, expires_at, min_duration_seconds,
                        reserved_price_vnd, reserved_reward_vnd, reserved_fee_vnd,
                        ended_at, end_reason, created_at, updated_at
                    )
                    VALUES (?, ?, ?, ?, ?, 'ATT_ABANDONED',
                            clock_timestamp(), clock_timestamp() + interval '15 minutes', 150,
                            ?, ?, ?, clock_timestamp(), 'TEST_FILL', clock_timestamp(), clock_timestamp())
                    """,
                    partId, s1, student.getId(), seq, "ATT-FILL" + seq + "AAAAAA",
                    V1_PRICE, V1_REWARD, V1_FEE
            );
        }
        // Now student has 3 real starts + 7 fill rows = 10 starts today -> s2 start hits daily limit
        mvc.perform(post("/api/surveys/" + s2 + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("DAILY_PARTICIPATION_LIMIT_REACHED"));

        // Verify zero secretCompletionCode leak in audit logs
        List<String> leaked = jdbc.queryForList(
                "SELECT metadata_json FROM audit_logs WHERE metadata_json LIKE ?",
                String.class,
                "%" + SECRET_CODE + "%"
        );
        assertThat(leaked).isEmpty();

        assertGlobalLedgerBalanced();
    }

    @Test
    void reservedLastSlotSubmitConsumesAttemptAndSettlesFromAttemptReservedWithoutHoldExhaustion() throws Exception {
        provisionAdmin();
        Cookie adminSession = enrollAdminMfa(loginAdminStep1());
        Cookie xsrf = fetchCsrfCookie();
        Cookie creatorSession = loginStudent("b01-creator@example.invalid", "B01 Creator");
        Cookie studentSession = loginStudent("b01-student@example.invalid", "B01 Student");
        User creator = userRepository.findByEmail("b01-creator@example.invalid").orElseThrow();
        User student = userRepository.findByEmail("b01-student@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        long surveyId = createAndApproveSurvey(
                xsrf, creatorSession, adminSession,
                "Khao sat suat cuoi B01",
                null,
                Instant.now().plus(Duration.ofDays(3))
        );
        Long holdId = jdbc.queryForObject("SELECT approval_hold_id FROM surveys WHERE id = ?", Long.class, surveyId);

        // Missing CSRF token must return 403 CSRF_TOKEN_INVALID
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(studentSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // Empty active attempt lookup returns non-null envelope
        mvc.perform(get("/api/surveys/" + surveyId + "/attempts/active").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasActiveAttempt").value(false))
                .andExpect(jsonPath("$.data.attempt").doesNotExist());

        // Set survey to exactly 1 slot left (current=9, target=10, remaining_vnd=5000)
        jdbc.update("UPDATE surveys SET current_responses = 9 WHERE id = ?", surveyId);
        jdbc.update("UPDATE wallet_holds SET remaining_vnd = ? WHERE id = ?", V1_PRICE, holdId);

        MvcResult startRes = mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"b01-last-slot\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String startBody = startRes.getResponse().getContentAsString();
        assertThat(startBody).doesNotContain(SECRET_CODE);
        long attemptId = objectMapper.readTree(startBody).at("/data/attemptId").asLong();
        long startJournalId = jdbc.queryForObject("SELECT start_journal_id FROM attempts WHERE id = ?", Long.class, attemptId);

        // Verify exact double-entry ATTEMPT_RESERVE entries
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE journal_id = ? AND account_code = 'survey_free' AND direction = 'DEBIT' AND amount_vnd = ?", Integer.class, startJournalId, V1_PRICE))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE journal_id = ? AND account_code = 'attempt_reserved' AND direction = 'CREDIT' AND amount_vnd = ?", Integer.class, startJournalId, V1_PRICE))
                .isEqualTo(1);

        // Hold remaining_vnd is now 0 while status remains ACTIVE
        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, holdId)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM wallet_holds WHERE id = ?", String.class, holdId)).isEqualTo("ACTIVE");

        // Secret code must not appear in /attempts/active or /participations/me
        assertThat(mvc.perform(get("/api/surveys/" + surveyId + "/attempts/active").cookie(studentSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).doesNotContain(SECRET_CODE);
        assertThat(mvc.perform(get("/api/participations/me").cookie(studentSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).doesNotContain(SECRET_CODE);

        // B-01: submitting on the reserved last slot MUST succeed (settles from attempt_reserved, NOT remaining_vnd)
        mvc.perform(post("/api/surveys/" + surveyId + "/submit")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(student.getId()))
                        .param("completionCode", SECRET_CODE)
                        .param("durationSeconds", "200"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT state FROM attempts WHERE id = ?", String.class, attemptId))
                .isEqualTo("ATT_SUBMITTED");
        assertThat(jdbc.queryForObject("SELECT status FROM surveys WHERE id = ?", String.class, surveyId))
                .isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT status FROM wallet_holds WHERE id = ?", String.class, holdId))
                .isEqualTo("SETTLED");
        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, holdId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, student.getId()))
                .isEqualTo(V1_REWARD);
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE survey_id = ? AND account_code = 'attempt_reserved' AND direction = 'DEBIT'", Long.class, surveyId))
                .isEqualTo(V1_PRICE);
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE survey_id = ? AND account_code = 'platform_revenue' AND direction = 'CREDIT'", Long.class, surveyId))
                .isEqualTo(V1_FEE);

        // Abandon error states: already submitted -> 409 ATTEMPT_NOT_ACTIVE; real second survey mismatch -> 404 ATTEMPT_NOT_FOUND
        long otherSurveyId = createAndApproveSurvey(
                xsrf, creatorSession, adminSession,
                "Khao sat thu hai cho ATTEMPT_NOT_FOUND",
                null,
                Instant.now().plus(Duration.ofDays(3))
        );
        mvc.perform(post("/api/surveys/" + surveyId + "/attempts/" + attemptId + "/abandon")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ATTEMPT_NOT_ACTIVE"));
        mvc.perform(post("/api/surveys/" + otherSurveyId + "/attempts/" + attemptId + "/abandon")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("ATTEMPT_NOT_FOUND"));

        // Ensure neither metadata_json nor reason leaks secretCompletionCode
        List<String> leakedReason = jdbc.queryForList(
                "SELECT reason FROM audit_logs WHERE reason LIKE ?",
                String.class,
                "%" + SECRET_CODE + "%"
        );
        assertThat(leakedReason).isEmpty();

        assertGlobalLedgerBalanced();
    }

    @Test
    void legacySubmitDrainingLastFreeSlotKeepsHoldActiveForConcurrentReservedAttempt() throws Exception {
        provisionAdmin();
        Cookie adminSession = enrollAdminMfa(loginAdminStep1());
        Cookie xsrf = fetchCsrfCookie();
        Cookie creatorSession = loginStudent("mr2-creator@example.invalid", "MR2 Creator");
        Cookie reservedStudentSession = loginStudent("mr2-reserved@example.invalid", "MR2 Reserved");
        Cookie legacyStudentSession = loginStudent("mr2-legacy@example.invalid", "MR2 Legacy");
        User creator = userRepository.findByEmail("mr2-creator@example.invalid").orElseThrow();
        User reservedStudent = userRepository.findByEmail("mr2-reserved@example.invalid").orElseThrow();
        User legacyStudent = userRepository.findByEmail("mr2-legacy@example.invalid").orElseThrow();
        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        long surveyId = createAndApproveSurvey(
                xsrf, creatorSession, adminSession,
                "Khao sat tron reserved va legacy submit",
                null,
                Instant.now().plus(Duration.ofDays(3))
        );
        Long holdId = jdbc.queryForObject("SELECT approval_hold_id FROM surveys WHERE id = ?", Long.class, surveyId);

        // Leave exactly 2 slots and 2*P remaining_vnd
        jdbc.update("UPDATE surveys SET current_responses = 8 WHERE id = ?", surveyId);
        jdbc.update("UPDATE wallet_holds SET remaining_vnd = ? WHERE id = ?", 2L * V1_PRICE, holdId);

        // Student A reserves slot #9 (attempt_reserved=P, remaining_vnd=P, status=ACTIVE)
        MvcResult startRes = mvc.perform(post("/api/surveys/" + surveyId + "/attempts/start")
                        .cookie(xsrf, reservedStudentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"mr2-student-a\"}"))
                .andExpect(status().isOk())
                .andReturn();
        long attemptId = objectMapper.readTree(startRes.getResponse().getContentAsString()).at("/data/attemptId").asLong();
        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, holdId))
                .isEqualTo(V1_PRICE);
        assertThat(jdbc.queryForObject("SELECT status FROM wallet_holds WHERE id = ?", String.class, holdId))
                .isEqualTo("ACTIVE");

        // Student B (no active attempt) submits directly into slot #10 -> remaining_vnd drops to 0, MUST stay ACTIVE!
        mvc.perform(post("/api/surveys/" + surveyId + "/submit")
                        .cookie(xsrf, legacyStudentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(legacyStudent.getId()))
                        .param("completionCode", SECRET_CODE)
                        .param("durationSeconds", "200"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT remaining_vnd FROM wallet_holds WHERE id = ?", Long.class, holdId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM wallet_holds WHERE id = ?", String.class, holdId))
                .isEqualTo("ACTIVE");

        // Student A submits their validly reserved attempt -> MUST succeed and flip hold to SETTLED
        mvc.perform(post("/api/surveys/" + surveyId + "/submit")
                        .cookie(xsrf, reservedStudentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(reservedStudent.getId()))
                        .param("completionCode", SECRET_CODE)
                        .param("durationSeconds", "200"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT state FROM attempts WHERE id = ?", String.class, attemptId))
                .isEqualTo("ATT_SUBMITTED");
        assertThat(jdbc.queryForObject("SELECT status FROM surveys WHERE id = ?", String.class, surveyId))
                .isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT status FROM wallet_holds WHERE id = ?", String.class, holdId))
                .isEqualTo("SETTLED");
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, legacyStudent.getId()))
                .isEqualTo(V1_REWARD);
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, reservedStudent.getId()))
                .isEqualTo(V1_REWARD);
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE survey_id = ? AND account_code = 'platform_revenue' AND direction = 'CREDIT'", Long.class, surveyId))
                .isEqualTo(2L * V1_FEE);

        assertGlobalLedgerBalanced();
    }
}
