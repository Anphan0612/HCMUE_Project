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
import org.springframework.jdbc.UncategorizedSQLException;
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
 * S3-03 PostgreSQL 16 integration tests verifying:
 * - Surveys always start as DRAFT (never auto-published, J0 wallet untouched)
 * - Owner-only draft editing (non-owner student and even MFA-verified ADMIN receive 403)
 * - Unified validation (HTTPS-only URL, purpose/consent length, duration <= 20m, deadline lead)
 * - Research group ownership enforcement on draft create/update
 * - Explicit quote confirmation & 409 QUOTE_CHANGED guard when pricing changes before submit
 * - DB trigger trg_surveys_immutable_pricing_after_draft locks pricing snapshot after leaving DRAFT
 * - Audit logs omit secretCompletionCode; cancel flow enforces allowed states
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
class SurveyDraftQuoteSubmitPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "draft-admin@example.invalid";
    private static final String ADMIN_PASSWORD = "DraftAdminPass#2026!";
    private static final String VALID_PURPOSE = "Nghien cuu thoi quen tu hoc cua sinh vien nam 1-4 nham cai thien phuong phap giang day.";
    private static final String VALID_CONSENT = "Nguoi tham gia hoan toan tu nguyen, co quyen dung bat cu luc nao va du lieu chi dung cho NCKH.";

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
        admin.setFullName("Draft Reviewer Admin");
        admin.setRole("ADMIN");
        admin.setTrustLevel(2);
        admin.setAccountStatus("ACTIVE");
        admin.setProfileSelfDeclared(false);
        User saved = userRepository.saveAndFlush(admin);

        jdbc.update(
                "INSERT INTO admin_credentials (user_id, password_hash, failed_login_attempts, updated_at) VALUES (?, ?, 0, clock_timestamp())",
                saved.getId(),
                passwordEncoder.encode(ADMIN_PASSWORD)
        );
        return saved;
    }

    private Cookie enrollAndVerifyAdmin() throws Exception {
        Cookie xsrf = fetchCsrfCookie();
        MvcResult loginRes = mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie pendingSession = loginRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(pendingSession).isNotNull();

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

    @Test
    void authAndMfaPendingBoundariesProtectSurveyDraftEndpoints() throws Exception {
        Cookie xsrf = fetchCsrfCookie();

        mvc.perform(get("/api/surveys/mine"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mvc.perform(put("/api/surveys/1")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        provisionAdmin();
        MvcResult loginRes = mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie pendingSession = loginRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);

        mvc.perform(get("/api/surveys/mine").cookie(pendingSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));
    }

    @Test
    void draftLifecycleDoesNotPublishOrHoldWalletAndEnforcesOwnerOnlyAccess() throws Exception {
        Cookie ownerSession = loginStudent("draft-owner@example.invalid", "Draft Owner");
        Cookie otherSession = loginStudent("draft-other@example.invalid", "Other Student");
        User owner = userRepository.findByEmail("draft-owner@example.invalid").orElseThrow();
        User other = userRepository.findByEmail("draft-other@example.invalid").orElseThrow();
        Cookie xsrf = fetchCsrfCookie();

        // Give owner a wallet with 200,000 VND; draft creation & submit MUST leave it untouched (J0)
        jdbc.update(
                "INSERT INTO wallets (user_id, available_balance, pending_balance, total_earned, updated_at) VALUES (?, 200000, 0, 0, clock_timestamp())",
                owner.getId()
        );

        Long ownerGroupId = jdbc.queryForObject(
                "INSERT INTO research_groups (owner_user_id, name, created_at, updated_at) VALUES (?, 'Owner NCKH Group', clock_timestamp(), clock_timestamp()) RETURNING id",
                Long.class,
                owner.getId()
        );
        Long otherGroupId = jdbc.queryForObject(
                "INSERT INTO research_groups (owner_user_id, name, created_at, updated_at) VALUES (?, 'Other NCKH Group', clock_timestamp(), clock_timestamp()) RETURNING id",
                Long.class,
                other.getId()
        );

        // Linking another user's research group is forbidden
        mvc.perform(post("/api/surveys")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Group Ownership Check",
                                  "externalFormUrl": "https://forms.example.invalid/group-idor",
                                  "durationMinutes": 5,
                                  "targetResponses": 10,
                                  "researchGroupId": %d
                                }
                                """.formatted(otherGroupId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Create draft omitting secretCompletionCode -> CSPRNG 12-char Base32 generated, status=DRAFT
        Instant futureDeadline = Instant.now().plus(Duration.ofDays(14));
        MvcResult createRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Khao sat DRAFT dau tien",
                                  "description": "Mo ta ngan",
                                  "externalFormUrl": "HTTPS://Forms.Example.INVALID/Draft-1?Keep=Case",
                                  "durationMinutes": 5,
                                  "targetResponses": 10,
                                  "researchGroupId": %d,
                                  "targetFaculty": "Khoa hoc Giao duc",
                                  "targetMajor": "Giao duc hoc",
                                  "targetAcademicYear": 2,
                                  "deadlineAt": "%s"
                                }
                                """.formatted(ownerGroupId, futureDeadline.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.pricingTier").value("S"))
                .andExpect(jsonPath("$.data.pricingConfigVersion").value(1))
                .andExpect(jsonPath("$.data.totalBudget").value(50000))
                .andExpect(jsonPath("$.data.releaseMode").value("SIMULATED"))
                .andExpect(jsonPath("$.data.externalFormUrl").value("https://forms.example.invalid/Draft-1?Keep=Case"))
                .andReturn();

        JsonNode createdData = objectMapper.readTree(createRes.getResponse().getContentAsString()).at("/data");
        long surveyId = createdData.get("id").asLong();
        String generatedCode = createdData.get("secretCompletionCode").asText();
        assertThat(generatedCode).matches("^[A-Z2-7]{12}$");

        // Never auto-published in GET /api/surveys
        mvc.perform(get("/api/surveys").cookie(otherSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        // Wallet untouched (J0)
        Long balanceAfterDraft = jdbc.queryForObject(
                "SELECT available_balance FROM wallets WHERE user_id = ?",
                Long.class,
                owner.getId()
        );
        assertThat(balanceAfterDraft).isEqualTo(200_000L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wallet_holds", Integer.class)).isZero();

        // Owner sees survey in GET /api/surveys/mine; other student does not
        mvc.perform(get("/api/surveys/mine").cookie(ownerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(surveyId))
                .andExpect(jsonPath("$.data[0].secretCompletionCode").value(generatedCode));
        mvc.perform(get("/api/surveys/mine").cookie(otherSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        // Audit log recorded SURVEY_DRAFT_CREATED and NEVER contains secretCompletionCode
        List<String> createAuditMeta = jdbc.queryForList(
                "SELECT metadata_json FROM audit_logs WHERE action = 'SURVEY_DRAFT_CREATED'",
                String.class
        );
        assertThat(createAuditMeta).hasSize(1);
        assertThat(createAuditMeta.get(0)).doesNotContain(generatedCode);

        // Owner edits draft from Tier S (5m x 10 = 50k) -> Tier M (8m x 15 = 150k), omits secretCompletionCode (must preserve!)
        mvc.perform(put("/api/surveys/" + surveyId)
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Khao sat DRAFT da cap nhat",
                                  "description": "Mo ta cap nhat",
                                  "researchPurpose": "%s",
                                  "consentText": "%s",
                                  "externalFormUrl": "https://docs.google.com/forms/d/e/Updated/viewform",
                                  "durationMinutes": 8,
                                  "targetResponses": 15,
                                  "researchGroupId": %d,
                                  "targetAcademicYear": 3,
                                  "deadlineAt": "%s"
                                }
                                """.formatted(VALID_PURPOSE, VALID_CONSENT, ownerGroupId, futureDeadline.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.pricingTier").value("M"))
                .andExpect(jsonPath("$.data.pricePerResponse").value(10000))
                .andExpect(jsonPath("$.data.rewardPerResponse").value(6000))
                .andExpect(jsonPath("$.data.platformFeePerResponse").value(4000))
                .andExpect(jsonPath("$.data.totalBudget").value(150000))
                .andExpect(jsonPath("$.data.secretCompletionCode").value(generatedCode));

        // Owner cannot attach another user's researchGroupId via PUT
        mvc.perform(put("/api/surveys/" + surveyId)
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Khao sat group IDOR tren PUT",
                                  "externalFormUrl": "https://forms.example.invalid/put-idor",
                                  "durationMinutes": 8,
                                  "targetResponses": 15,
                                  "researchGroupId": %d
                                }
                                """.formatted(otherGroupId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Non-owner cannot view DRAFT via GET /api/surveys/{id}
        mvc.perform(get("/api/surveys/" + surveyId).cookie(otherSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Missing CSRF token on S3-03 mutations is rejected (403 CSRF_TOKEN_INVALID)
        mvc.perform(post("/api/surveys")
                        .cookie(xsrf, ownerSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"CSRF check draft\",\"externalFormUrl\":\"https://forms.example.invalid/csrf\",\"durationMinutes\":5,\"targetResponses\":10}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));
        mvc.perform(put("/api/surveys/" + surveyId)
                        .cookie(xsrf, ownerSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"CSRF check put\",\"externalFormUrl\":\"https://forms.example.invalid/csrf\",\"durationMinutes\":5,\"targetResponses\":10}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));
        mvc.perform(post("/api/surveys/" + surveyId + "/submit-for-approval")
                        .cookie(xsrf, ownerSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":1,\"confirmedTotalBudgetVnd\":150000,\"consentDisclaimerConfirmed\":true}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));
        mvc.perform(post("/api/surveys/" + surveyId + "/cancel")
                        .cookie(xsrf, ownerSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // Spoofed creatorId query param on POST /api/surveys is rejected
        mvc.perform(post("/api/surveys?creatorId=" + other.getId())
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Spoof creatorId test\",\"externalFormUrl\":\"https://forms.example.invalid/spoof\",\"durationMinutes\":5,\"targetResponses\":10}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Non-owner student AND MFA-verified ADMIN are both forbidden from editing/submitting/cancelling
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        for (Cookie intruder : List.of(otherSession, adminSession)) {
            mvc.perform(put("/api/surveys/" + surveyId)
                            .cookie(xsrf, intruder)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "title": "Intruder edit attempt",
                                      "externalFormUrl": "https://forms.example.invalid/hack",
                                      "durationMinutes": 5,
                                      "targetResponses": 10
                                    }
                                    """))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

            mvc.perform(post("/api/surveys/" + surveyId + "/submit-for-approval")
                            .cookie(xsrf, intruder)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"confirmedPricingConfigVersion\":1,\"confirmedTotalBudgetVnd\":150000,\"consentDisclaimerConfirmed\":true}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

            mvc.perform(post("/api/surveys/" + surveyId + "/cancel")
                            .cookie(xsrf, intruder)
                            .header("X-XSRF-TOKEN", xsrf.getValue()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
        }

        // Stale quote guard: Admin changes pricing to v2 (Tier M = 12,000 VND -> 15 * 12,000 = 180,000 VND)
        mvc.perform(put("/api/admin/pricing")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "priceSVnd": 6000,
                                  "priceMVnd": 12000,
                                  "priceLVnd": 22000,
                                  "rewardRateBps": 6000,
                                  "reason": "Update before draft submit"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2));

        // Submit with old v1 quote -> 409 QUOTE_CHANGED, remains DRAFT
        mvc.perform(post("/api/surveys/" + surveyId + "/submit-for-approval")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":1,\"confirmedTotalBudgetVnd\":150000,\"consentDisclaimerConfirmed\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("QUOTE_CHANGED"));

        // Submit with consentDisclaimerConfirmed=false -> 400 CONSENT_CONFIRMATION_REQUIRED
        mvc.perform(post("/api/surveys/" + surveyId + "/submit-for-approval")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":2,\"confirmedTotalBudgetVnd\":180000,\"consentDisclaimerConfirmed\":false}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("CONSENT_CONFIRMATION_REQUIRED"));

        // Submit with confirmed v2 quote -> PENDING_APPROVAL (still NOT ACTIVE, wallet still untouched)
        mvc.perform(post("/api/surveys/" + surveyId + "/submit-for-approval")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":2,\"confirmedTotalBudgetVnd\":180000,\"consentDisclaimerConfirmed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.data.pricingConfigVersion").value(2))
                .andExpect(jsonPath("$.data.totalBudget").value(180000))
                .andExpect(jsonPath("$.data.quoteConfirmedBudgetVnd").value(180000))
                .andExpect(jsonPath("$.data.submittedAt").isNotEmpty());

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, owner.getId()))
                .isEqualTo(200_000L);
        mvc.perform(get("/api/surveys").cookie(otherSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        // Editing or re-submitting after leaving DRAFT is rejected with 409
        mvc.perform(put("/api/surveys/" + surveyId)
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Cannot edit after submit",
                                  "externalFormUrl": "https://forms.example.invalid/locked",
                                  "durationMinutes": 5,
                                  "targetResponses": 10
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_EDITABLE"));

        mvc.perform(post("/api/surveys/" + surveyId + "/submit-for-approval")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":2,\"confirmedTotalBudgetVnd\":180000,\"consentDisclaimerConfirmed\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_DRAFT"));

        // Non-owner cannot view PENDING_APPROVAL via GET /api/surveys/{id}
        mvc.perform(get("/api/surveys/" + surveyId).cookie(otherSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // DB trigger unconditionally blocks mutating pricing snapshot columns, terms, creator_id, and 2-step status revert to DRAFT
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE surveys SET price_per_response = 1 WHERE id = ?",
                surveyId
        )).isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("SURVEY_PRICING_IMMUTABLE");

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE surveys SET status = 'DRAFT' WHERE id = ?",
                surveyId
        )).isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("SURVEY_PRICING_IMMUTABLE");

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE surveys SET external_form_url = 'https://evil.example.invalid/phish' WHERE id = ?",
                surveyId
        )).isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("SURVEY_PRICING_IMMUTABLE");

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE surveys SET research_purpose = 'Mutated purpose text after submission!' WHERE id = ?",
                surveyId
        )).isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("SURVEY_PRICING_IMMUTABLE");

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE surveys SET consent_text = 'Mutated consent text after submission!' WHERE id = ?",
                surveyId
        )).isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("SURVEY_PRICING_IMMUTABLE");

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE surveys SET creator_id = ? WHERE id = ?",
                other.getId(),
                surveyId
        )).isInstanceOf(UncategorizedSQLException.class)
                .hasMessageContaining("SURVEY_PRICING_IMMUTABLE");

        // Owner cancels PENDING_APPROVAL -> CANCELLED; second cancel/edit/submit rejected with 409
        mvc.perform(post("/api/surveys/" + surveyId + "/cancel")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.cancelledAt").isNotEmpty());

        mvc.perform(post("/api/surveys/" + surveyId + "/cancel")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_CANNOT_BE_CANCELLED"));

        mvc.perform(put("/api/surveys/" + surveyId)
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Cannot edit cancelled\",\"externalFormUrl\":\"https://forms.example.invalid/cancelled\",\"durationMinutes\":5,\"targetResponses\":10}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_EDITABLE"));

        mvc.perform(post("/api/surveys/" + surveyId + "/submit-for-approval")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":2,\"confirmedTotalBudgetVnd\":180000,\"consentDisclaimerConfirmed\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_DRAFT"));

        // Verify all 4 audit actions exist and none leak secretCompletionCode
        List<String> actions = jdbc.queryForList(
                "SELECT action FROM audit_logs WHERE action LIKE 'SURVEY_%' ORDER BY id ASC",
                String.class
        );
        assertThat(actions).containsExactly(
                "SURVEY_DRAFT_CREATED",
                "SURVEY_DRAFT_UPDATED",
                "SURVEY_SUBMITTED_FOR_APPROVAL",
                "SURVEY_CANCELLED"
        );
        Integer leakCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE metadata_json LIKE ?",
                Integer.class,
                "%" + generatedCode + "%"
        );
        assertThat(leakCount).isZero();
    }

    @Test
    void validationBlocksUnsafeUrlsMissingConsentAndInvalidDeadlines() throws Exception {
        Cookie ownerSession = loginStudent("val-owner@example.invalid", "Validation Owner");
        Cookie xsrf = fetchCsrfCookie();

        for (String badUrl : List.of(
                "http://docs.google.com/forms/d/e/123/viewform",
                "javascript:alert(1)",
                "https://127.0.0.1/form",
                "https://localhost/form"
        )) {
            mvc.perform(post("/api/surveys")
                            .cookie(xsrf, ownerSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "title": "URL validation check",
                                      "externalFormUrl": "%s",
                                      "durationMinutes": 5,
                                      "targetResponses": 10
                                    }
                                    """.formatted(badUrl)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_EXTERNAL_FORM_URL"));
        }

        // Past deadline rejected
        String pastDeadline = Instant.now().minus(Duration.ofHours(2)).toString();
        mvc.perform(post("/api/surveys")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Past deadline check",
                                  "externalFormUrl": "https://forms.example.invalid/past",
                                  "durationMinutes": 5,
                                  "targetResponses": 10,
                                  "deadlineAt": "%s"
                                }
                                """.formatted(pastDeadline)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DEADLINE"));

        // Draft without purpose/consent saves cleanly, but submit-for-approval rejects MISSING_RESEARCH_PURPOSE
        MvcResult draftNoPurposeRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Draft missing purpose",
                                  "externalFormUrl": "https://forms.example.invalid/missing-purpose",
                                  "durationMinutes": 5,
                                  "targetResponses": 10
                                }
                                """))
                .andExpect(status().isOk())
                .andReturn();
        long noPurposeId = objectMapper.readTree(draftNoPurposeRes.getResponse().getContentAsString()).at("/data/id").asLong();

        mvc.perform(post("/api/surveys/" + noPurposeId + "/submit-for-approval")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":1,\"confirmedTotalBudgetVnd\":50000,\"consentDisclaimerConfirmed\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MISSING_RESEARCH_PURPOSE"));

        // Purpose present, consent missing -> MISSING_CONSENT_TEXT
        MvcResult draftNoConsentRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Draft missing consent",
                                  "researchPurpose": "%s",
                                  "externalFormUrl": "https://forms.example.invalid/missing-consent",
                                  "durationMinutes": 5,
                                  "targetResponses": 10
                                }
                                """.formatted(VALID_PURPOSE)))
                .andExpect(status().isOk())
                .andReturn();
        long noConsentId = objectMapper.readTree(draftNoConsentRes.getResponse().getContentAsString()).at("/data/id").asLong();

        mvc.perform(post("/api/surveys/" + noConsentId + "/submit-for-approval")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":1,\"confirmedTotalBudgetVnd\":50000,\"consentDisclaimerConfirmed\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MISSING_CONSENT_TEXT"));

        // DB CHECK constraint rejects raw http:// insert and invalid target_batch (0 / 100)
        User owner = userRepository.findByEmail("val-owner@example.invalid").orElseThrow();
        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO surveys (creator_id, title, external_form_url, duration_minutes, target_responses, current_responses,
                                     price_per_response, reward_per_response, total_budget, status, created_at, updated_at)
                VALUES (?, 'Raw HTTP Insert', 'http://forms.example.invalid/insecure', 5, 10, 0,
                        5000, 3000, 50000, 'DRAFT', clock_timestamp(), clock_timestamp())
                """,
                owner.getId()
        )).isInstanceOf(DataIntegrityViolationException.class);

        for (int badBatch : new int[]{0, 100}) {
            assertThatThrownBy(() -> jdbc.update(
                    """
                    INSERT INTO surveys (creator_id, title, external_form_url, duration_minutes, target_responses, current_responses,
                                         price_per_response, reward_per_response, total_budget, status, target_batch, created_at, updated_at)
                    VALUES (?, 'Bad Batch Insert', 'https://forms.example.invalid/batch', 5, 10, 0,
                            5000, 3000, 50000, 'DRAFT', ?, clock_timestamp(), clock_timestamp())
                    """,
                    owner.getId(),
                    badBatch
            )).isInstanceOf(DataIntegrityViolationException.class);
        }

        // Deadline > 180 days rejected
        String tooFarDeadline = Instant.now().plus(Duration.ofDays(181)).toString();
        mvc.perform(post("/api/surveys")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Deadline too far check",
                                  "externalFormUrl": "https://forms.example.invalid/far-deadline",
                                  "durationMinutes": 5,
                                  "targetResponses": 10,
                                  "deadlineAt": "%s"
                                }
                                """.formatted(tooFarDeadline)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DEADLINE"));

        // Purpose 19 chars and consent 19 chars rejected on submit-for-approval
        String nineteenChars = "a".repeat(19);
        MvcResult shortFieldsRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Short purpose 19 chars",
                                  "researchPurpose": "%s",
                                  "consentText": "%s",
                                  "externalFormUrl": "https://forms.example.invalid/short-19",
                                  "durationMinutes": 5,
                                  "targetResponses": 10
                                }
                                """.formatted(nineteenChars, nineteenChars)))
                .andExpect(status().isOk())
                .andReturn();
        long shortFieldsId = objectMapper.readTree(shortFieldsRes.getResponse().getContentAsString()).at("/data/id").asLong();
        mvc.perform(post("/api/surveys/" + shortFieldsId + "/submit-for-approval")
                        .cookie(xsrf, ownerSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedPricingConfigVersion\":1,\"confirmedTotalBudgetVnd\":50000,\"consentDisclaimerConfirmed\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MISSING_RESEARCH_PURPOSE"));
    }
}
