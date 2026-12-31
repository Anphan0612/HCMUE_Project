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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S3-01 PostgreSQL 16 integration tests verifying:
 * - Flyway V7 seed v1 and RBAC/MFA boundaries on pricing endpoints
 * - Quote endpoint exact S/M/L math and >20 minute rejection (without touching wallet)
 * - Admin config updates are append-only, audited, and preserve old survey snapshots
 * - Validation rejects >20m tier cutoffs, inverted tier prices, invalid bps, and short reasons
 * - Concurrent admin pricing updates serialize cleanly under advisory lock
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
class PricingEnginePostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "pricing-admin@example.invalid";
    private static final String ADMIN_PASSWORD = "PricingAdminPass#2026!";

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
    void cleanTablesAndRestorePricingV1() {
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
        admin.setFullName("Pricing Admin");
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
                .andExpect(jsonPath("$.data.mfaVerified").value(false))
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
        JsonNode setupJson = objectMapper.readTree(setupRes.getResponse().getContentAsString());
        String base32Secret = setupJson.at("/data/base32Secret").asText();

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

    @Test
    void v7SeedBaselineAndRbacBoundaries() throws Exception {
        // Unauthenticated blocked
        mvc.perform(get("/api/pricing/active"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        mvc.perform(get("/api/admin/pricing"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // Student can view active pricing, forbidden from admin pricing, and admin metadata is NOT leaked
        Cookie studentSession = loginStudent("pricing-student@example.invalid", "Pricing Student");
        mvc.perform(get("/api/pricing/active").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.currencyCode").value("VND"))
                .andExpect(jsonPath("$.data.roundingMode").value("HALF_UP_1_VND"))
                .andExpect(jsonPath("$.data.releaseMode").value("SIMULATED"))
                .andExpect(jsonPath("$.data.priceSVnd").value(5000))
                .andExpect(jsonPath("$.data.priceMVnd").value(10000))
                .andExpect(jsonPath("$.data.priceLVnd").value(20000))
                .andExpect(jsonPath("$.data.rewardRateBps").value(6000))
                .andExpect(jsonPath("$.data.createdBy").doesNotExist())
                .andExpect(jsonPath("$.data.createdByEmail").doesNotExist())
                .andExpect(jsonPath("$.data.changeReason").doesNotExist());

        mvc.perform(get("/api/admin/pricing").cookie(studentSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // MFA-pending admin is blocked from both business pricing and admin pricing
        provisionAdmin();
        Cookie pendingSession = loginAdminStep1();
        mvc.perform(get("/api/pricing/active").cookie(pendingSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));
        mvc.perform(get("/api/admin/pricing").cookie(pendingSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));
    }

    @Test
    void quoteEndpointCoversTiersAndRejectsOver20MinutesWithoutHoldingWallet() throws Exception {
        Cookie studentSession = loginStudent("quote-student@example.invalid", "Quote Student");
        Cookie xsrf = fetchCsrfCookie();
        User student = userRepository.findByEmail("quote-student@example.invalid").orElseThrow();
        jdbc.update(
                "INSERT INTO wallets (user_id, available_balance, pending_balance, total_earned, updated_at) VALUES (?, 500000, 0, 0, clock_timestamp())",
                student.getId()
        );

        // Tier S (5 min)
        mvc.perform(post("/api/pricing/quote")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMinutes\":5,\"targetResponses\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pricingTier").value("S"))
                .andExpect(jsonPath("$.data.pricePerResponse").value(5000))
                .andExpect(jsonPath("$.data.rewardPerResponse").value(3000))
                .andExpect(jsonPath("$.data.platformFeePerResponse").value(2000))
                .andExpect(jsonPath("$.data.totalBudget").value(50000));

        // Tier M (10 min)
        mvc.perform(post("/api/pricing/quote")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMinutes\":10,\"targetResponses\":20}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pricingTier").value("M"))
                .andExpect(jsonPath("$.data.pricePerResponse").value(10000))
                .andExpect(jsonPath("$.data.totalBudget").value(200000));

        // Tier L (20 min)
        mvc.perform(post("/api/pricing/quote")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMinutes\":20,\"targetResponses\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pricingTier").value("L"))
                .andExpect(jsonPath("$.data.pricePerResponse").value(20000))
                .andExpect(jsonPath("$.data.totalBudget").value(200000));

        // Missing CSRF token on POST /api/pricing/quote is rejected
        mvc.perform(post("/api/pricing/quote")
                        .cookie(xsrf, studentSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMinutes\":5,\"targetResponses\":10}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // Fractional JSON number rejected (accept-float-as-int: false)
        mvc.perform(post("/api/pricing/quote")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMinutes\":20.9,\"targetResponses\":10}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_JSON_PAYLOAD"));

        // >20 min rejected at quote endpoint
        mvc.perform(post("/api/pricing/quote")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMinutes\":21,\"targetResponses\":10}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("DURATION_NOT_SUPPORTED"));

        // >20 min rejected on survey creation WITHOUT touching wallet balance
        mvc.perform(post("/api/surveys?creatorId=" + student.getId())
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Too Long Survey",
                                  "description": "Should be rejected",
                                  "externalFormUrl": "https://forms.example.invalid/long",
                                  "durationMinutes": 21,
                                  "targetResponses": 10
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("DURATION_NOT_SUPPORTED"));

        Long balanceAfter = jdbc.queryForObject(
                "SELECT available_balance FROM wallets WHERE user_id = ?",
                Long.class,
                student.getId()
        );
        assertThat(balanceAfter).isEqualTo(500_000L);
    }

    @Test
    void adminConfigUpdateAuditedAndDoesNotMutateExistingSurveySnapshots() throws Exception {
        Cookie studentSession = loginStudent("snap-student@example.invalid", "Snapshot Student");
        User student = userRepository.findByEmail("snap-student@example.invalid").orElseThrow();
        jdbc.update(
                "INSERT INTO wallets (user_id, available_balance, pending_balance, total_earned, updated_at) VALUES (?, 1000000, 0, 0, clock_timestamp())",
                student.getId()
        );
        Cookie xsrf = fetchCsrfCookie();

        // 1. Create Survey #1 as DRAFT under pricing v1 (10 min -> M, 20 samples) and submit to lock snapshot
        MvcResult survey1Res = mvc.perform(post("/api/surveys?creatorId=" + student.getId())
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Survey Under V1",
                                  "description": "Snapshot check v1",
                                  "researchPurpose": "Kiem tra snapshot gia bat bien cho phien ban bang gia v1.",
                                  "consentText": "Nguoi tham gia tu nguyen va du lieu chi dung cho muc dich kiem thu NCKH.",
                                  "externalFormUrl": "https://forms.example.invalid/v1",
                                  "durationMinutes": 10,
                                  "targetResponses": 20,
                                  "secretCompletionCode": "V1-PAYOUT-CODE-123"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.pricingConfigVersion").value(1))
                .andExpect(jsonPath("$.data.pricingTier").value("M"))
                .andExpect(jsonPath("$.data.pricePerResponse").value(10000))
                .andExpect(jsonPath("$.data.rewardPerResponse").value(6000))
                .andExpect(jsonPath("$.data.platformFeePerResponse").value(4000))
                .andExpect(jsonPath("$.data.rewardRateBpsSnapshot").value(6000))
                .andExpect(jsonPath("$.data.totalBudget").value(200000))
                .andReturn();
        long survey1Id = objectMapper.readTree(survey1Res.getResponse().getContentAsString()).at("/data/id").asLong();

        mvc.perform(post("/api/surveys/" + survey1Id + "/submit-for-approval")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":1,\"confirmedTotalBudgetVnd\":200000,\"consentDisclaimerConfirmed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING_APPROVAL"));

        // 2. Verified admin updates pricing to v2 with non-round M price (12001 VND, 6500 bps)
        User admin = provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        mvc.perform(put("/api/admin/pricing")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "priceSVnd": 7000,
                                  "priceMVnd": 12001,
                                  "priceLVnd": 25000,
                                  "rewardRateBps": 6500,
                                  "reason": "Pilot Q2 adjustment"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.tierMRewardVnd").value(7801))
                .andExpect(jsonPath("$.data.tierMPlatformFeeVnd").value(4200));

        // 2b. Student reading GET /api/pricing/active after v2 still sees NO admin email/ID/reason (SR-01)
        mvc.perform(get("/api/pricing/active").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.priceMVnd").value(12001))
                .andExpect(jsonPath("$.data.createdBy").doesNotExist())
                .andExpect(jsonPath("$.data.createdByEmail").doesNotExist())
                .andExpect(jsonPath("$.data.changeReason").doesNotExist());

        // 3. History lists [v2, v1] and audit_logs contains PRICING_CONFIG_UPDATED with full metadata
        mvc.perform(get("/api/admin/pricing/history").cookie(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.items[0].version").value(2))
                .andExpect(jsonPath("$.data.items[0].active").value(true))
                .andExpect(jsonPath("$.data.items[1].version").value(1))
                .andExpect(jsonPath("$.data.items[1].active").value(false));

        Map<String, Object> auditRow = jdbc.queryForMap(
                "SELECT actor_user_id, client_ip, metadata_json FROM audit_logs WHERE action = 'PRICING_CONFIG_UPDATED' AND reason = 'Pilot Q2 adjustment'"
        );
        assertThat(((Number) auditRow.get("actor_user_id")).longValue()).isEqualTo(admin.getId());
        assertThat((String) auditRow.get("client_ip")).isNotBlank();
        JsonNode meta = objectMapper.readTree((String) auditRow.get("metadata_json"));
        assertThat(meta.get("previousVersion").asInt()).isEqualTo(1);
        assertThat(meta.get("newVersion").asInt()).isEqualTo(2);
        assertThat(meta.get("newPriceMVnd").asLong()).isEqualTo(12001L);
        assertThat(meta.get("newRewardRateBps").asInt()).isEqualTo(6500);

        // 4. Existing Survey #1 retains immutable v1 snapshot in API & PostgreSQL
        mvc.perform(get("/api/surveys/" + survey1Id).cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pricingConfigVersion").value(1))
                .andExpect(jsonPath("$.data.pricePerResponse").value(10000))
                .andExpect(jsonPath("$.data.rewardPerResponse").value(6000))
                .andExpect(jsonPath("$.data.platformFeePerResponse").value(4000))
                .andExpect(jsonPath("$.data.rewardRateBpsSnapshot").value(6000))
                .andExpect(jsonPath("$.data.totalBudget").value(200000));

        Integer rawV1Version = jdbc.queryForObject(
                "SELECT pricing_config_version FROM surveys WHERE id = ?",
                Integer.class,
                survey1Id
        );
        assertThat(rawV1Version).isEqualTo(1);

        // 4b. Approve Survey #1 via S3-04 moderation (creates hold = 200,000 VND) and verify payout uses v1 reward (6,000 VND, not 7,801)
        mvc.perform(post("/api/admin/surveys/" + survey1Id + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"approve-v1-snapshot-it\",\"note\":\"Approve V1 snapshot IT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        Cookie respondentSession = loginStudent("payout-student@example.invalid", "Payout Student");
        User respondent = userRepository.findByEmail("payout-student@example.invalid").orElseThrow();
        mvc.perform(post("/api/surveys/" + survey1Id + "/submit")
                        .cookie(xsrf, respondentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(respondent.getId()))
                        .param("completionCode", "V1-PAYOUT-CODE-123")
                        .param("durationSeconds", "300"))
                .andExpect(status().isOk());

        Long respondentBalance = jdbc.queryForObject(
                "SELECT available_balance FROM wallets WHERE user_id = ?",
                Long.class,
                respondent.getId()
        );
        assertThat(respondentBalance).isEqualTo(6_000L);

        Long creatorPendingAfter = jdbc.queryForObject(
                "SELECT pending_balance FROM wallets WHERE user_id = ?",
                Long.class,
                student.getId()
        );
        Long holdRemainingAfter = jdbc.queryForObject(
                "SELECT wh.remaining_vnd FROM wallet_holds wh JOIN surveys s ON s.approval_hold_id = wh.id WHERE s.id = ?",
                Long.class,
                survey1Id
        );
        assertThat(creatorPendingAfter).isEqualTo(190_000L);
        assertThat(holdRemainingAfter).isEqualTo(190_000L);
        Long platformRevenue = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE survey_id = ? AND account_code = 'platform_revenue' AND direction = 'CREDIT'",
                Long.class,
                survey1Id
        );
        assertThat(platformRevenue).isEqualTo(4_000L);

        // 5. New Survey #2 uses v2 snapshot
        mvc.perform(post("/api/surveys?creatorId=" + student.getId())
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Survey Under V2",
                                  "description": "Snapshot check v2",
                                  "externalFormUrl": "https://forms.example.invalid/v2",
                                  "durationMinutes": 10,
                                  "targetResponses": 20
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.pricingConfigVersion").value(2))
                .andExpect(jsonPath("$.data.pricingTier").value("M"))
                .andExpect(jsonPath("$.data.pricePerResponse").value(12001))
                .andExpect(jsonPath("$.data.rewardPerResponse").value(7801))
                .andExpect(jsonPath("$.data.platformFeePerResponse").value(4200))
                .andExpect(jsonPath("$.data.rewardRateBpsSnapshot").value(6500))
                .andExpect(jsonPath("$.data.totalBudget").value(240020));
    }

    @Test
    void adminConfigValidationRejectsOver20MinutesAndInvalidPrices() throws Exception {
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        // Missing CSRF token on PUT /api/admin/pricing is rejected
        mvc.perform(put("/api/admin/pricing")
                        .cookie(xsrf, adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "priceSVnd": 5000,
                                  "priceMVnd": 10000,
                                  "priceLVnd": 20000,
                                  "rewardRateBps": 6000,
                                  "reason": "Missing CSRF check"
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // Fractional JSON price rejected (accept-float-as-int: false)
        mvc.perform(put("/api/admin/pricing")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "priceSVnd": 5000.9,
                                  "priceMVnd": 10000,
                                  "priceLVnd": 20000,
                                  "rewardRateBps": 6000,
                                  "reason": "Float rejected check"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_JSON_PAYLOAD"));

        mvc.perform(put("/api/admin/pricing")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "priceSVnd": 5000,
                                  "priceMVnd": 10000,
                                  "priceLVnd": 20000,
                                  "rewardRateBps": 6000,
                                  "tierLMaxMinutes": 21,
                                  "reason": "Extend beyond 20m"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("DURATION_NOT_SUPPORTED"));

        mvc.perform(put("/api/admin/pricing")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "priceSVnd": 15000,
                                  "priceMVnd": 10000,
                                  "priceLVnd": 20000,
                                  "rewardRateBps": 6000,
                                  "reason": "Inverted tier prices"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PRICING_CONFIG"));

        mvc.perform(put("/api/admin/pricing")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "priceSVnd": 5000,
                                  "priceMVnd": 10000,
                                  "priceLVnd": 20000,
                                  "rewardRateBps": 10001,
                                  "reason": "Reward over 100 percent"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PRICING_CONFIG"));

        mvc.perform(put("/api/admin/pricing")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "priceSVnd": 5000,
                                  "priceMVnd": 10000,
                                  "priceLVnd": 20000,
                                  "rewardRateBps": 6000,
                                  "reason": "ok"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    void concurrentAdminPricingUpdatesSerializeCleanly() throws Exception {
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        CountDownLatch done = new CountDownLatch(2);
        try {
            List<String> payloads = List.of(
                    """
                    {"priceSVnd":6000,"priceMVnd":11000,"priceLVnd":21000,"rewardRateBps":6100,"reason":"Concurrent update A"}
                    """,
                    """
                    {"priceSVnd":6500,"priceMVnd":11500,"priceLVnd":22000,"rewardRateBps":6200,"reason":"Concurrent update B"}
                    """
            );

            Future<Integer> f1 = pool.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    return mvc.perform(put("/api/admin/pricing")
                                    .cookie(xsrf, adminSession)
                                    .header("X-XSRF-TOKEN", xsrf.getValue())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(payloads.get(0)))
                            .andReturn().getResponse().getStatus();
                } finally {
                    done.countDown();
                }
            });

            Future<Integer> f2 = pool.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    return mvc.perform(put("/api/admin/pricing")
                                    .cookie(xsrf, adminSession)
                                    .header("X-XSRF-TOKEN", xsrf.getValue())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(payloads.get(1)))
                            .andReturn().getResponse().getStatus();
                } finally {
                    done.countDown();
                }
            });

            assertThat(done.await(15, TimeUnit.SECONDS)).isTrue();
            assertThat(f1.get()).isEqualTo(200);
            assertThat(f2.get()).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }

        List<Integer> versions = jdbc.queryForList(
                "SELECT version FROM pricing_configs ORDER BY version ASC",
                Integer.class
        );
        assertThat(versions).containsExactly(1, 2, 3);

        Integer activeCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing_configs WHERE is_active = TRUE",
                Integer.class
        );
        assertThat(activeCount).isEqualTo(1);

        List<String> configReasons = jdbc.queryForList(
                "SELECT change_reason FROM pricing_configs WHERE version IN (2, 3) ORDER BY version ASC",
                String.class
        );
        assertThat(configReasons).containsExactlyInAnyOrder("Concurrent update A", "Concurrent update B");

        List<Map<String, Object>> auditRows = jdbc.queryForList(
                "SELECT reason, metadata_json FROM audit_logs WHERE action = 'PRICING_CONFIG_UPDATED' ORDER BY id ASC"
        );
        assertThat(auditRows).hasSize(2);
        List<String> auditReasons = new ArrayList<>();
        List<String> transitions = new ArrayList<>();
        for (Map<String, Object> row : auditRows) {
            auditReasons.add((String) row.get("reason"));
            JsonNode meta = objectMapper.readTree((String) row.get("metadata_json"));
            transitions.add(meta.get("previousVersion").asInt() + "->" + meta.get("newVersion").asInt());
        }
        assertThat(auditReasons).containsExactlyInAnyOrder("Concurrent update A", "Concurrent update B");
        assertThat(transitions).containsExactlyInAnyOrder("1->2", "2->3");
    }

    @Test
    void databaseConstraintsRejectInvalidPricingAndSupportLegacySurveyInserts() {
        // 1. Partial unique index rejects second active pricing_configs row
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO pricing_configs (
                    version, is_active, currency_code,
                    tier_s_max_minutes, tier_m_max_minutes, tier_l_max_minutes,
                    price_s_vnd, price_m_vnd, price_l_vnd,
                    reward_rate_bps, rounding_mode, change_reason
                )
                VALUES (99, TRUE, 'VND', 5, 10, 20, 5000, 10000, 20000, 6000, 'HALF_UP_1_VND', 'Duplicate active')
                """
        )).isInstanceOf(DataIntegrityViolationException.class);

        // 2. CHECK constraint rejects tier_l_max_minutes > 20
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO pricing_configs (
                    version, is_active, currency_code,
                    tier_s_max_minutes, tier_m_max_minutes, tier_l_max_minutes,
                    price_s_vnd, price_m_vnd, price_l_vnd,
                    reward_rate_bps, rounding_mode, change_reason
                )
                VALUES (98, FALSE, 'VND', 5, 10, 21, 5000, 10000, 20000, 6000, 'HALF_UP_1_VND', 'Over 20m cap')
                """
        )).isInstanceOf(DataIntegrityViolationException.class);

        // 3. CHECK constraint rejects reward_per_response > price_per_response on surveys
        User creator = new User();
        creator.setEmail("constraint-check@example.invalid");
        creator.setFullName("Constraint User");
        creator.setRole("STUDENT");
        creator.setAccountStatus("ACTIVE");
        User savedCreator = userRepository.saveAndFlush(creator);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO surveys (creator_id, title, external_form_url, duration_minutes, target_responses, current_responses,
                                     price_per_response, reward_per_response, total_budget, status, created_at, updated_at)
                VALUES (?, 'Bad Pricing Survey', 'https://forms.example.invalid/bad', 5, 10, 0,
                        5000, 6000, 50000, 'ACTIVE', clock_timestamp(), clock_timestamp())
                """,
                savedCreator.getId()
        )).isInstanceOf(DataIntegrityViolationException.class);

        // 4. Legacy-shape INSERT omitting all 6 new snapshot columns succeeds cleanly
        Long legacyId = jdbc.queryForObject(
                """
                INSERT INTO surveys (creator_id, title, external_form_url, duration_minutes, target_responses, current_responses,
                                     price_per_response, reward_per_response, total_budget, status, created_at, updated_at)
                VALUES (?, 'Legacy Shape Survey', 'https://forms.example.invalid/legacy', 5, 10, 0,
                        5000, 3000, 50000, 'PENDING_APPROVAL', clock_timestamp(), clock_timestamp())
                RETURNING id
                """,
                Long.class,
                savedCreator.getId()
        );
        assertThat(legacyId).isNotNull();
    }
}
