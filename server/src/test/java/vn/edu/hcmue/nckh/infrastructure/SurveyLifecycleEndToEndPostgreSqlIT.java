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
import org.springframework.dao.DataIntegrityViolationException;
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

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S3-06 end-to-end PostgreSQL 16 integration tests covering:
 * - Full transactional lifecycle: DRAFT -> edit -> submit-for-approval -> admin MFA approve (hold)
 *   -> pricing update v2 -> pause (blocks catalog & submit) -> extend deadline (keeps v1 price,
 *   target, and held budget immutable) -> resume -> extend while ACTIVE -> student submit (P = R + F)
 * - Strict rejection of unknown fields (targetResponses/totalBudget) on extend-deadline
 * - Zero-IDOR ownership enforcement (non-owner student AND verified ADMIN receive 403 ACCESS_DENIED)
 * - Auth/MFA boundaries, invalid state transitions, expired/full/no-hold guards
 * - Concurrent 2-thread CyclicBarrier race between pause and submit preserving strict consistency
 * - Audit log completeness without secretCompletionCode leaks, and V12 schema CHECK constraint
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
class SurveyLifecycleEndToEndPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "lifecycle-admin@example.invalid";
    private static final String VALID_PURPOSE = "Nghien cuu vong doi khao sat tu tao ban nhap den cong khai.";
    private static final String VALID_CONSENT = "Nguoi tham gia tu nguyen va duoc bao mat thong tin theo muc dich NCKH.";
    private static final String SECRET_CODE = "S306-LIFE-CODE";

    // Independent expected values from V7 pricing v1 (S tier: P = 5,000, bps = 6,000 => R = 3,000, F = 2,000, N = 10 => budget = 50,000)
    private static final long V1_PRICE = 5_000L;
    private static final long V1_REWARD = 3_000L;
    private static final long V1_FEE = 2_000L;
    private static final int TARGET_N = 10;
    private static final long HOLD_TOTAL = 50_000L;
    private static final long SEED_CREDIT = 500_000L;
    private static final long AVAILABLE_AFTER_HOLD = 450_000L;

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
        admin.setFullName("Lifecycle Admin");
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
                                  "reason": "Seed credit for S3-06 lifecycle IT",
                                  "idempotencyKey": "s306-seed-%s"
                                }
                                """.formatted(userId, amountVnd, UUID.randomUUID())))
                .andExpect(status().isOk());
    }

    private long createDraftSubmitAndApprove(
            Cookie xsrf,
            Cookie creatorSession,
            Cookie adminSession,
            String title,
            Instant deadlineAt
    ) throws Exception {
        MvcResult createRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "%s",
                                  "description": "Mo ta vong doi E2E",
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
                                deadlineAt,
                                SECRET_CODE
                        )))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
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
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING_APPROVAL"));

        mvc.perform(post("/api/admin/surveys/" + surveyId + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"approve-" + UUID.randomUUID() + "\",\"note\":\"Approved for S3-06\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        return surveyId;
    }

    @Test
    void fullEndToEndLifecycleFromDraftToActivePauseExtendResumeAndSubmit() throws Exception {
        provisionAdmin();
        Cookie adminSession = enrollAdminMfa(loginAdminStep1());
        Cookie creatorSession = loginStudent("e2e-creator@example.invalid", "E2E Creator");
        Cookie studentSession = loginStudent("e2e-student@example.invalid", "E2E Student");
        User creator = userRepository.findByEmail("e2e-creator@example.invalid").orElseThrow();
        User student = userRepository.findByEmail("e2e-student@example.invalid").orElseThrow();
        Cookie xsrf = fetchCsrfCookie();

        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);

        // Include non-zero sub-microsecond nanos deterministically to guard PostgreSQL TIMESTAMPTZ precision alignment
        Instant initialDeadline = Instant.now().plus(Duration.ofDays(2)).truncatedTo(ChronoUnit.MICROS).plusNanos(789);

        // 1. Create DRAFT (J0: hidden from catalog, wallet untouched)
        MvcResult createRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Khao sat ban nhap ban dau",
                                  "description": "Mo ta ban dau",
                                  "researchPurpose": "%s",
                                  "consentText": "%s",
                                  "externalFormUrl": "https://forms.example.invalid/e2e",
                                  "durationMinutes": 5,
                                  "targetResponses": %d,
                                  "deadlineAt": "%s",
                                  "secretCompletionCode": "%s"
                                }
                                """.formatted(VALID_PURPOSE, VALID_CONSENT, TARGET_N, initialDeadline, SECRET_CODE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.pricingConfigVersion").value(1))
                .andExpect(jsonPath("$.data.totalBudget").value(HOLD_TOTAL))
                .andReturn();
        long surveyId = objectMapper.readTree(createRes.getResponse().getContentAsString()).at("/data/id").asLong();

        // 2. Edit DRAFT while still DRAFT
        mvc.perform(put("/api/surveys/" + surveyId)
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Khao sat E2E da cap nhat",
                                  "description": "Mo ta da cap nhat",
                                  "researchPurpose": "%s",
                                  "consentText": "%s",
                                  "externalFormUrl": "https://forms.example.invalid/e2e-v2",
                                  "durationMinutes": 5,
                                  "targetResponses": %d,
                                  "deadlineAt": "%s",
                                  "secretCompletionCode": "%s"
                                }
                                """.formatted(VALID_PURPOSE, VALID_CONSENT, TARGET_N, initialDeadline, SECRET_CODE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("Khao sat E2E da cap nhat"));

        mvc.perform(get("/api/surveys/catalog").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));

        // 3. Submit for approval (PENDING_APPROVAL, J0)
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
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING_APPROVAL"));

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(SEED_CREDIT);

        // 4. Admin MFA approve -> atomic hold + ACTIVE
        mvc.perform(post("/api/admin/surveys/" + surveyId + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"e2e-approve-" + UUID.randomUUID() + "\",\"note\":\"OK\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(AVAILABLE_AFTER_HOLD);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(HOLD_TOTAL);

        mvc.perform(get("/api/surveys/catalog").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        // 5. Admin publishes NEW pricing v2 (higher S-tier price = 9,000 VND, 70% reward)
        mvc.perform(put("/api/admin/pricing")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "priceSVnd": 9000,
                                  "priceMVnd": 15000,
                                  "priceLVnd": 25000,
                                  "rewardRateBps": 7000,
                                  "reason": "Raise prices to v2 during active survey"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2));

        Long journalCountBeforeLifecycleOps = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals", Long.class);

        // 6. Owner PAUSES -> hidden from catalog, blocks non-owner detail & submit (J0)
        mvc.perform(post("/api/surveys/" + surveyId + "/pause")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"))
                .andExpect(jsonPath("$.data.pausedAt").isNotEmpty());

        mvc.perform(get("/api/surveys/catalog").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));

        mvc.perform(get("/api/surveys").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        mvc.perform(get("/api/surveys/" + surveyId).cookie(studentSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mvc.perform(post("/api/surveys/" + surveyId + "/submit")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(student.getId()))
                        .param("completionCode", SECRET_CODE)
                        .param("durationSeconds", "200"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_ACTIVE"));

        // 7. Reject unknown fields (cannot mutate targetResponses/totalBudget/pricePerResponse) and invalid dates
        Instant extendedDeadline1 = Instant.now().plus(Duration.ofDays(10));
        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + extendedDeadline1 + "\",\"targetResponses\":20}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("UNSUPPORTED_FIELD"));

        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + extendedDeadline1 + "\",\"totalBudget\":100000,\"pricePerResponse\":9000}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("UNSUPPORTED_FIELD"));

        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + initialDeadline + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("NEW_DEADLINE_MUST_BE_LATER"));

        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + initialDeadline.minus(Duration.ofHours(1)) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("NEW_DEADLINE_MUST_BE_LATER"));

        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + Instant.now().plus(Duration.ofMinutes(30)) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("NEW_DEADLINE_MUST_BE_LATER"));

        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + Instant.now().plus(Duration.ofDays(200)) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DEADLINE"));

        // Pause when already PAUSED -> 409 SURVEY_NOT_ACTIVE; creator still views own PAUSED detail
        mvc.perform(post("/api/surveys/" + surveyId + "/pause")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_ACTIVE"));
        mvc.perform(get("/api/surveys/" + surveyId).cookie(creatorSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"))
                .andExpect(jsonPath("$.data.pausedAt").isNotEmpty());
        mvc.perform(get("/api/surveys/creator/surveys/" + surveyId).cookie(creatorSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"))
                .andExpect(jsonPath("$.data.pausedAt").isNotEmpty());

        // 8. Valid extend-deadline while PAUSED preserves v1 snapshot, targetResponses, and hold (J0)
        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + extendedDeadline1 + "\",\"reason\":\"Them thoi gian thu mau\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"))
                .andExpect(jsonPath("$.data.deadlineExtensionCount").value(1))
                .andExpect(jsonPath("$.data.deadlineExtendedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.pricingConfigVersion").value(1))
                .andExpect(jsonPath("$.data.pricePerResponse").value(V1_PRICE))
                .andExpect(jsonPath("$.data.rewardPerResponse").value(V1_REWARD))
                .andExpect(jsonPath("$.data.platformFeePerResponse").value(V1_FEE))
                .andExpect(jsonPath("$.data.targetResponses").value(TARGET_N))
                .andExpect(jsonPath("$.data.totalBudget").value(HOLD_TOTAL));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals", Long.class))
                .isEqualTo(journalCountBeforeLifecycleOps);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId()))
                .isEqualTo(HOLD_TOTAL);
        assertThat(jdbc.queryForObject("SELECT wh.remaining_vnd FROM wallet_holds wh JOIN surveys s ON s.approval_hold_id = wh.id WHERE s.id = ?", Long.class, surveyId))
                .isEqualTo(HOLD_TOTAL);

        // 9. RESUME -> visible in catalog again; 2nd extension while ACTIVE
        mvc.perform(post("/api/surveys/" + surveyId + "/resume")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.resumedAt").isNotEmpty());

        mvc.perform(get("/api/surveys/catalog").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        Instant extendedDeadline2 = Instant.now().plus(Duration.ofDays(20));
        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + extendedDeadline2 + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deadlineExtensionCount").value(2))
                .andExpect(jsonPath("$.data.pricingConfigVersion").value(1))
                .andExpect(jsonPath("$.data.pricePerResponse").value(V1_PRICE));

        // 10. Student submits and receives exact V1 reward (3,000 VND, not v2's 6,300 VND)
        mvc.perform(post("/api/surveys/" + surveyId + "/submit")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(student.getId()))
                        .param("completionCode", SECRET_CODE)
                        .param("durationSeconds", "200"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, student.getId()))
                .isEqualTo(V1_REWARD);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, creator.getId()))
                .isEqualTo(HOLD_TOTAL - V1_PRICE);
        assertThat(jdbc.queryForObject("SELECT wh.remaining_vnd FROM wallet_holds wh JOIN surveys s ON s.approval_hold_id = wh.id WHERE s.id = ?", Long.class, surveyId))
                .isEqualTo(HOLD_TOTAL - V1_PRICE);
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE survey_id = ? AND account_code = 'platform_revenue' AND direction = 'CREDIT'", Long.class, surveyId))
                .isEqualTo(V1_FEE);

        // Non-owner student MUST NOT see lifecycle metadata (pausedAt/resumedAt/deadlineExtendedAt/deadlineExtensionCount)
        mvc.perform(get("/api/surveys/" + surveyId).cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pausedAt").doesNotExist())
                .andExpect(jsonPath("$.data.resumedAt").doesNotExist())
                .andExpect(jsonPath("$.data.deadlineExtendedAt").doesNotExist())
                .andExpect(jsonPath("$.data.deadlineExtensionCount").doesNotExist());

        // Global double-entry balance invariant: SUM(DEBIT) == SUM(CREDIT)
        Long totalDebit = jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE direction = 'DEBIT'", Long.class);
        Long totalCredit = jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE direction = 'CREDIT'", Long.class);
        assertThat(totalDebit).isEqualTo(totalCredit);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals", Long.class))
                .isEqualTo(journalCountBeforeLifecycleOps + 1);

        // 11. Audit logs recorded cleanly without leaking secretCompletionCode
        List<String> actions = jdbc.queryForList(
                "SELECT action FROM audit_logs WHERE action IN ('SURVEY_PAUSED', 'SURVEY_RESUMED', 'SURVEY_DEADLINE_EXTENDED') ORDER BY id",
                String.class
        );
        assertThat(actions).containsExactly("SURVEY_PAUSED", "SURVEY_DEADLINE_EXTENDED", "SURVEY_RESUMED", "SURVEY_DEADLINE_EXTENDED");

        List<String> leaked = jdbc.queryForList(
                "SELECT metadata_json FROM audit_logs WHERE metadata_json LIKE ?",
                String.class,
                "%" + SECRET_CODE + "%"
        );
        assertThat(leaked).isEmpty();
    }

    @Test
    void enforcesZeroIdorStateGuardsExpiredFullNoHoldConcurrentPauseRaceAndV12Constraint() throws Exception {
        provisionAdmin();
        Cookie xsrf = fetchCsrfCookie();
        Cookie pendingAdmin = loginAdminStep1();

        // Auth & MFA boundaries BEFORE enrollAdminMfa rotates/revokes pendingAdmin!
        mvc.perform(post("/api/surveys/1/pause").cookie(xsrf).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        mvc.perform(post("/api/surveys/1/extend-deadline")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + Instant.now().plus(Duration.ofDays(5)) + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        mvc.perform(post("/api/surveys/1/resume").cookie(xsrf, pendingAdmin).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));
        mvc.perform(post("/api/surveys/1/extend-deadline")
                        .cookie(xsrf, pendingAdmin)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + Instant.now().plus(Duration.ofDays(5)) + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        Cookie adminSession = enrollAdminMfa(pendingAdmin);
        Cookie creatorSession = loginStudent("guard-creator@example.invalid", "Guard Creator");
        Cookie otherStudentSession = loginStudent("guard-other@example.invalid", "Other Student");
        Cookie respondentSession = loginStudent("guard-resp@example.invalid", "Respondent");
        User creator = userRepository.findByEmail("guard-creator@example.invalid").orElseThrow();
        User respondent = userRepository.findByEmail("guard-resp@example.invalid").orElseThrow();

        seedSimulatedCredit(xsrf, adminSession, creator.getId(), SEED_CREDIT);
        long surveyId = createDraftSubmitAndApprove(
                xsrf, creatorSession, adminSession,
                "Khao sat kiem tra quyen va race",
                Instant.now().plus(Duration.ofDays(3))
        );
        String futureBody = "{\"newDeadlineAt\":\"" + Instant.now().plus(Duration.ofDays(10)) + "\"}";

        // Zero-IDOR: non-owner student AND verified ADMIN receive 403 ACCESS_DENIED
        for (Cookie caller : List.of(otherStudentSession, adminSession)) {
            mvc.perform(post("/api/surveys/" + surveyId + "/pause").cookie(xsrf, caller).header("X-XSRF-TOKEN", xsrf.getValue()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
            mvc.perform(post("/api/surveys/" + surveyId + "/resume").cookie(xsrf, caller).header("X-XSRF-TOKEN", xsrf.getValue()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
            mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                            .cookie(xsrf, caller)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(futureBody))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
        }

        // Invalid transition: resume while ACTIVE -> 409 SURVEY_NOT_PAUSED
        mvc.perform(post("/api/surveys/" + surveyId + "/resume").cookie(xsrf, creatorSession).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_PAUSED"));

        // Draft survey cannot be paused or extended
        MvcResult draftRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Ban nhap khong duoc pause",
                                  "externalFormUrl": "https://forms.example.invalid/draft-only",
                                  "durationMinutes": 5,
                                  "targetResponses": 10
                                }
                                """))
                .andExpect(status().isOk())
                .andReturn();
        long draftId = objectMapper.readTree(draftRes.getResponse().getContentAsString()).at("/data/id").asLong();
        mvc.perform(post("/api/surveys/" + draftId + "/pause").cookie(xsrf, creatorSession).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_ACTIVE"));
        mvc.perform(post("/api/surveys/" + draftId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(futureBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_EXTENDABLE"));

        // 2-thread CyclicBarrier race between owner PAUSE and eligible student SUBMIT
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        int pauseStatus;
        int submitStatus;
        try {
            Future<Integer> pauseFuture = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return mvc.perform(post("/api/surveys/" + surveyId + "/pause")
                                .cookie(xsrf, creatorSession)
                                .header("X-XSRF-TOKEN", xsrf.getValue()))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> submitFuture = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return mvc.perform(post("/api/surveys/" + surveyId + "/submit")
                                .cookie(xsrf, respondentSession)
                                .header("X-XSRF-TOKEN", xsrf.getValue())
                                .param("studentId", String.valueOf(respondent.getId()))
                                .param("completionCode", SECRET_CODE)
                                .param("durationSeconds", "200"))
                        .andReturn().getResponse().getStatus();
            });
            pauseStatus = pauseFuture.get(10, TimeUnit.SECONDS);
            submitStatus = submitFuture.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(pauseStatus).isEqualTo(200);
        assertThat(submitStatus).isIn(200, 409);
        assertThat(jdbc.queryForObject("SELECT status FROM surveys WHERE id = ?", String.class, surveyId))
                .isEqualTo("PAUSED");

        int finalResponses = jdbc.queryForObject("SELECT current_responses FROM surveys WHERE id = ?", Integer.class, surveyId);
        long pendingAfter = jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ?", Long.class, creator.getId());
        long holdAfter = jdbc.queryForObject("SELECT wh.remaining_vnd FROM wallet_holds wh JOIN surveys s ON s.approval_hold_id = wh.id WHERE s.id = ?", Long.class, surveyId);
        Long studentBal = jdbc.query(
                "SELECT available_balance FROM wallets WHERE user_id = ?",
                rs -> rs.next() ? rs.getLong(1) : 0L,
                respondent.getId()
        );
        if (submitStatus == 200) {
            assertThat(finalResponses).isEqualTo(1);
            assertThat(pendingAfter).isEqualTo(HOLD_TOTAL - V1_PRICE);
            assertThat(holdAfter).isEqualTo(HOLD_TOTAL - V1_PRICE);
            assertThat(studentBal).isEqualTo(V1_REWARD);
        } else {
            assertThat(finalResponses).isZero();
            assertThat(pendingAfter).isEqualTo(HOLD_TOTAL);
            assertThat(holdAfter).isEqualTo(HOLD_TOTAL);
            assertThat(studentBal).isZero();
        }

        // Expired PAUSED survey cannot resume or extend
        Instant futureDeadline = Instant.now().plus(Duration.ofDays(30));
        String futureExtendBody = "{\"newDeadlineAt\":\"" + futureDeadline + "\"}";
        jdbc.update("UPDATE surveys SET deadline_at = ? WHERE id = ?", Timestamp.from(Instant.now().minus(Duration.ofMinutes(10))), surveyId);
        mvc.perform(post("/api/surveys/" + surveyId + "/resume").cookie(xsrf, creatorSession).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_DEADLINE_PASSED"));
        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(futureExtendBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_DEADLINE_PASSED"));

        // M2: SURVEY_FULL guard on resume and extend-deadline
        jdbc.update("UPDATE surveys SET deadline_at = ?, current_responses = target_responses WHERE id = ?", Timestamp.from(Instant.now().plus(Duration.ofDays(3))), surveyId);
        mvc.perform(post("/api/surveys/" + surveyId + "/resume").cookie(xsrf, creatorSession).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_FULL"));
        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(futureExtendBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_FULL"));

        // M2: INSUFFICIENT_SURVEY_HOLD & SURVEY_HOLD_NOT_ACTIVE guards
        jdbc.update("UPDATE surveys SET current_responses = 0 WHERE id = ?", surveyId);
        Long holdId = jdbc.queryForObject("SELECT approval_hold_id FROM surveys WHERE id = ?", Long.class, surveyId);
        jdbc.update("UPDATE wallet_holds SET remaining_vnd = ? WHERE id = ?", V1_PRICE - 1L, holdId);
        mvc.perform(post("/api/surveys/" + surveyId + "/resume").cookie(xsrf, creatorSession).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_SURVEY_HOLD"));
        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(futureExtendBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_SURVEY_HOLD"));

        jdbc.update("UPDATE wallet_holds SET remaining_vnd = ?, status = 'RELEASED' WHERE id = ?", HOLD_TOTAL, holdId);
        mvc.perform(post("/api/surveys/" + surveyId + "/resume").cookie(xsrf, creatorSession).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_HOLD_NOT_ACTIVE"));
        mvc.perform(post("/api/surveys/" + surveyId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(futureExtendBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_HOLD_NOT_ACTIVE"));

        // M2: SURVEY_HOLD_NOT_CONFIGURED (legacy PAUSED row with approval_hold_id = NULL)
        Long noHoldPausedId = jdbc.queryForObject(
                """
                INSERT INTO surveys (
                    creator_id, title, external_form_url, duration_minutes, target_responses, current_responses,
                    price_per_response, reward_per_response, platform_fee_per_response, total_budget,
                    pricing_tier, pricing_config_version, reward_rate_bps_snapshot, status, deadline_at, created_at, updated_at
                )
                VALUES (?, 'Legacy Paused No Hold', 'https://forms.example.invalid/no-hold', 5, 10, 0,
                        5000, 3000, 2000, 50000, 'S', 1, 6000, 'PAUSED', ?, clock_timestamp(), clock_timestamp())
                RETURNING id
                """,
                Long.class,
                creator.getId(),
                Timestamp.from(Instant.now().plus(Duration.ofDays(3)))
        );
        mvc.perform(post("/api/surveys/" + noHoldPausedId + "/resume").cookie(xsrf, creatorSession).header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_HOLD_NOT_CONFIGURED"));
        mvc.perform(post("/api/surveys/" + noHoldPausedId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(futureExtendBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_HOLD_NOT_CONFIGURED"));

        // Also verify < opNow + 1h returns 400 INVALID_DEADLINE on a survey whose current deadline is null
        Long nullDeadlinePausedId = jdbc.queryForObject(
                """
                INSERT INTO surveys (
                    creator_id, title, external_form_url, duration_minutes, target_responses, current_responses,
                    price_per_response, reward_per_response, platform_fee_per_response, total_budget,
                    pricing_tier, pricing_config_version, reward_rate_bps_snapshot, status, deadline_at, created_at, updated_at
                )
                VALUES (?, 'Null Deadline Paused', 'https://forms.example.invalid/null-dl', 5, 10, 0,
                        5000, 3000, 2000, 50000, 'S', 1, 6000, 'PAUSED', NULL, clock_timestamp(), clock_timestamp())
                RETURNING id
                """,
                Long.class,
                creator.getId()
        );
        mvc.perform(post("/api/surveys/" + nullDeadlinePausedId + "/extend-deadline")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newDeadlineAt\":\"" + Instant.now().plus(Duration.ofMinutes(30)) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DEADLINE"));

        // V12 CHECK constraint rejects negative deadline_extension_count
        assertThatThrownBy(() -> jdbc.update("UPDATE surveys SET deadline_extension_count = -1 WHERE id = ?", draftId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
