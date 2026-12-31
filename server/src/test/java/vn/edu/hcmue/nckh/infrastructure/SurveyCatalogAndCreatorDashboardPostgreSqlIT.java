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

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
 * S3-05 PostgreSQL 16 integration tests verifying:
 * - Auth & MFA_REQUIRED boundaries on /catalog, /creator/dashboard, /creator/surveys/{id}
 * - ACTIVE-only catalog filtering (major/year/faculty/tier/duration/reward/search LIKE escape/eligibleOnly) & pagination
 * - Redaction of secretCompletionCode and creator email on catalog & non-owner detail
 * - Hardened participation guards on POST /api/surveys/{id}/submit
 * - Zero-IDOR cross-creator isolation (even when ACTIVE or requested by verified ADMIN)
 * - Creator dashboard KPIs, wallet/hold balances, status filters, and V11 indexes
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
class SurveyCatalogAndCreatorDashboardPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "catalog-admin@example.invalid";
    private final String testAdminCredential = "TestOnly-" + UUID.randomUUID();
    private static final String VALID_PURPOSE = "Nghien cuu tac dong cua hoc lieu so trong dao tao su pham.";
    private static final String VALID_CONSENT = "Nguoi tham gia tu nguyen va duoc bao mat thong tin theo muc dich NCKH.";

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
        admin.setFullName("Catalog Admin");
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

    private Long insertResearchGroup(Long ownerId, String name, String advisor) {
        return jdbc.queryForObject(
                """
                INSERT INTO research_groups (owner_user_id, name, advisor_name, created_at, updated_at)
                VALUES (?, ?, ?, clock_timestamp(), clock_timestamp())
                RETURNING id
                """,
                Long.class,
                ownerId,
                name,
                advisor
        );
    }

    private Long insertSurvey(
            Long creatorId,
            Long groupId,
            String title,
            String status,
            int durationMinutes,
            int targetResponses,
            int currentResponses,
            long pricePerResponse,
            long rewardPerResponse,
            String tier,
            String targetFaculty,
            String targetMajor,
            Integer targetYear,
            Integer targetBatch,
            Instant deadlineAt,
            Instant createdAt,
            String secretCode
    ) {
        long platformFee = pricePerResponse - rewardPerResponse;
        long totalBudget = pricePerResponse * targetResponses;
        Timestamp createdTs = createdAt == null ? Timestamp.from(Instant.now()) : Timestamp.from(createdAt);
        return jdbc.queryForObject(
                """
                INSERT INTO surveys (
                    creator_id, research_group_id, title, description, research_purpose, consent_text,
                    external_form_url, duration_minutes, target_responses, current_responses,
                    price_per_response, reward_per_response, platform_fee_per_response, total_budget,
                    pricing_tier, pricing_config_version, reward_rate_bps_snapshot,
                    status, target_faculty, target_major, target_academic_year, target_batch,
                    deadline_at, secret_completion_code, created_at, updated_at
                )
                VALUES (?, ?, ?, 'Mo ta ngan', ?, ?, 'https://forms.example.invalid/s', ?, ?, ?,
                        ?, ?, ?, ?, ?, 1, 7000,
                        ?, ?, ?, ?, ?,
                        ?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                creatorId,
                groupId,
                title,
                VALID_PURPOSE,
                VALID_CONSENT,
                durationMinutes,
                targetResponses,
                currentResponses,
                pricePerResponse,
                rewardPerResponse,
                platformFee,
                totalBudget,
                tier,
                status,
                targetFaculty,
                targetMajor,
                targetYear,
                targetBatch,
                deadlineAt == null ? null : Timestamp.from(deadlineAt),
                secretCode,
                createdTs,
                createdTs
        );
    }

    private Long createApprovedSurveyWithHold(
            Cookie creatorSession,
            Cookie adminSession,
            String title,
            String faculty,
            String major,
            Integer academicYear,
            int durationMinutes,
            int targetResponses,
            String secretCode
    ) throws Exception {
        Cookie xsrf = fetchCsrfCookie();
        String yearJson = academicYear == null ? "null" : String.valueOf(academicYear);
        String facultyJson = faculty == null ? "null" : "\"" + faculty + "\"";
        String majorJson = major == null ? "null" : "\"" + major + "\"";

        MvcResult createRes = mvc.perform(post("/api/surveys")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "%s",
                                  "description": "Mo ta khao sat test",
                                  "researchPurpose": "%s",
                                  "consentText": "%s",
                                  "externalFormUrl": "https://forms.example.invalid/%s",
                                  "durationMinutes": %d,
                                  "targetResponses": %d,
                                  "targetFaculty": %s,
                                  "targetMajor": %s,
                                  "targetAcademicYear": %s,
                                  "secretCompletionCode": "%s"
                                }
                                """.formatted(
                                title,
                                VALID_PURPOSE,
                                VALID_CONSENT,
                                UUID.randomUUID().toString().substring(0, 8),
                                durationMinutes,
                                targetResponses,
                                facultyJson,
                                majorJson,
                                yearJson,
                                secretCode
                        )))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode created = objectMapper.readTree(createRes.getResponse().getContentAsString()).path("data");
        long surveyId = created.path("id").asLong();
        long budget = created.path("totalBudget").asLong();
        int configVersion = created.path("pricingConfigVersion").asInt();

        mvc.perform(post("/api/surveys/" + surveyId + "/submit-for-approval")
                        .cookie(xsrf, creatorSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "confirmedPricingConfigVersion": %d,
                                  "confirmedTotalBudgetVnd": %d,
                                  "consentDisclaimerConfirmed": true
                                }
                                """.formatted(configVersion, budget)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING_APPROVAL"));

        mvc.perform(post("/api/admin/surveys/" + surveyId + "/approve")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"approve-" + UUID.randomUUID() + "\",\"note\":\"Approved for catalog IT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        return surveyId;
    }

    @Test
    void authAndMfaPendingBoundariesProtectDiscoveryAndCreatorEndpoints() throws Exception {
        mvc.perform(get("/api/surveys/catalog"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mvc.perform(get("/api/surveys/creator/dashboard"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mvc.perform(get("/api/surveys/creator/surveys/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        provisionAdmin();
        Cookie pendingAdmin = loginAdminStep1();

        mvc.perform(get("/api/surveys/catalog").cookie(pendingAdmin))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        mvc.perform(get("/api/surveys/creator/dashboard").cookie(pendingAdmin))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        mvc.perform(get("/api/surveys/creator/surveys/1").cookie(pendingAdmin))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));
    }

    @Test
    void catalogFiltersPaginationRedactionAndV11IndexesWorkAccurately() throws Exception {
        Cookie creatorSession = loginStudent("creator-cat@example.invalid", "Creator One");
        Cookie viewerSession = loginStudent("viewer-cat@example.invalid", "Viewer One");
        User creator = userRepository.findByEmail("creator-cat@example.invalid").orElseThrow();
        User viewer = userRepository.findByEmail("viewer-cat@example.invalid").orElseThrow();

        viewer.setFacultyName("Công nghệ thông tin");
        viewer.setMajorName("Sư phạm Tin");
        viewer.setAcademicYear(3);
        viewer.setBatch(49);
        userRepository.saveAndFlush(viewer);

        Long groupId = insertResearchGroup(creator.getId(), "Nhóm EduAI", "TS. Nguyễn Văn A");
        Instant now = Instant.now();

        // Eligible ACTIVE survey with % wildcard in title to verify LIKE escaping
        Long sEligible1 = insertSurvey(
                creator.getId(), groupId, "Khảo sát AI 100% thực tiễn", "ACTIVE",
                5, 20, 4, 5000, 3500, "S",
                "Công nghệ thông tin", "Sư phạm Tin", 3, 49,
                now.plus(Duration.ofDays(5)), now.minus(Duration.ofHours(1)), "SECRET-ELIG-1"
        );
        // Open ACTIVE survey (no targeting) - higher reward
        Long sEligibleOpen = insertSurvey(
                creator.getId(), null, "Khảo sát thói quen tự học", "ACTIVE",
                12, 30, 10, 10000, 7000, "M",
                null, null, null, null,
                now.plus(Duration.ofDays(2)), now.minus(Duration.ofHours(2)), "SECRET-OPEN-2"
        );
        // Ineligible ACTIVE survey (different major/year)
        Long sIneligible = insertSurvey(
                creator.getId(), null, "Khảo sát Sinh học lớp 10", "ACTIVE",
                15, 20, 0, 15000, 10500, "L",
                "Khoa Sinh học", "Sư phạm Sinh", 1, 51,
                now.plus(Duration.ofDays(4)), now.minus(Duration.ofHours(3)), "SECRET-INELIG-3"
        );
        // Expired ACTIVE survey (should NOT match eligibleOnly)
        Long sExpired = insertSurvey(
                creator.getId(), null, "Khảo sát đã hết hạn", "ACTIVE",
                5, 10, 0, 5000, 3500, "S",
                null, null, null, null,
                now.minus(Duration.ofMinutes(10)), now.minus(Duration.ofHours(5)), "SECRET-EXP-4"
        );
        // Non-ACTIVE statuses must NEVER appear in catalog
        insertSurvey(creator.getId(), null, "Draft hidden", "DRAFT", 5, 10, 0, 5000, 3500, "S", null, null, null, null, null, null, "SECRET-D");
        insertSurvey(creator.getId(), null, "Pending hidden", "PENDING_APPROVAL", 5, 10, 0, 5000, 3500, "S", null, null, null, null, null, null, "SECRET-P");
        insertSurvey(creator.getId(), null, "Paused hidden", "PAUSED", 5, 10, 0, 5000, 3500, "S", null, null, null, null, null, null, "SECRET-PA");
        insertSurvey(creator.getId(), null, "Completed hidden", "COMPLETED", 5, 10, 10, 5000, 3500, "S", null, null, null, null, null, null, "SECRET-C");
        insertSurvey(creator.getId(), null, "Closed hidden", "CLOSED", 5, 10, 0, 5000, 3500, "S", null, null, null, null, null, null, "SECRET-CL");
        insertSurvey(creator.getId(), null, "Cancelled hidden", "CANCELLED", 5, 10, 0, 5000, 3500, "S", null, null, null, null, null, null, "SECRET-CA");

        // All 4 ACTIVE surveys visible, zero secret code or creator email leaked
        MvcResult allRes = mvc.perform(get("/api/surveys/catalog?size=2&page=0").cookie(viewerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(4))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].id").value(sEligible1))
                .andExpect(jsonPath("$.data.items[0].rewardPerResponse").value(3500))
                .andExpect(jsonPath("$.data.items[0].durationMinutes").value(5))
                .andExpect(jsonPath("$.data.items[0].remainingSlots").value(16))
                .andExpect(jsonPath("$.data.items[0].researchGroupName").value("Nhóm EduAI"))
                .andExpect(jsonPath("$.data.items[0].secretCompletionCode").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].creatorEmail").doesNotExist())
                .andReturn();
        assertThat(allRes.getResponse().getContentAsString())
                .doesNotContain("SECRET-ELIG-1")
                .doesNotContain("creator-cat@example.invalid");

        // Sort reward_desc
        mvc.perform(get("/api/surveys/catalog?sort=reward_desc").cookie(viewerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(sIneligible));

        // LIKE wildcard escape: searching "100%" only matches the literal "100%" title (avoid double-encoding %25)
        mvc.perform(get("/api/surveys/catalog").param("search", "100%").cookie(viewerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(sEligible1));

        // Major + academicYear filter
        mvc.perform(get("/api/surveys/catalog?major=sư phạm tin&academicYear=3").cookie(viewerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(sEligible1));

        // eligibleOnly=true excludes ineligible and expired surveys
        mvc.perform(get("/api/surveys/catalog?eligibleOnly=true").cookie(viewerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.items[0].id").value(sEligible1))
                .andExpect(jsonPath("$.data.items[1].id").value(sEligibleOpen));

        // For creator, eligibleOnly=true excludes own surveys
        mvc.perform(get("/api/surveys/catalog?eligibleOnly=true").cookie(creatorSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));

        // Invalid filter params return 400 VALIDATION_ERROR
        mvc.perform(get("/api/surveys/catalog?academicYear=9").cookie(viewerSession))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mvc.perform(get("/api/surveys/catalog?sort=drop_table").cookie(viewerSession))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        // Size > 50 is clamped to 50
        mvc.perform(get("/api/surveys/catalog?size=500").cookie(viewerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.size").value(50));

        // Detail endpoint: viewer sees enriched fields without secret; creator sees secret
        mvc.perform(get("/api/surveys/" + sExpired).cookie(viewerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deadlinePassed").value(true))
                .andExpect(jsonPath("$.data.acceptingParticipation").value(false))
                .andExpect(jsonPath("$.data.participationBlockReason").value("SURVEY_DEADLINE_PASSED"))
                .andExpect(jsonPath("$.data.secretCompletionCode").doesNotExist());

        mvc.perform(get("/api/surveys/" + sEligible1).cookie(creatorSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ownSurvey").value(true))
                .andExpect(jsonPath("$.data.acceptingParticipation").value(false))
                .andExpect(jsonPath("$.data.participationBlockReason").value("CREATOR_CANNOT_PARTICIPATE"))
                .andExpect(jsonPath("$.data.secretCompletionCode").value("SECRET-ELIG-1"));

        // Verify V11 indexes exist on PostgreSQL 16
        List<String> indexes = jdbc.queryForList(
                """
                SELECT indexname FROM pg_indexes
                WHERE tablename = 'surveys'
                  AND indexname IN (
                      'idx_surveys_active_catalog',
                      'idx_surveys_active_targeting',
                      'idx_surveys_creator_status_updated'
                  )
                """,
                String.class
        );
        assertThat(indexes).containsExactlyInAnyOrder(
                "idx_surveys_active_catalog",
                "idx_surveys_active_targeting",
                "idx_surveys_creator_status_updated"
        );
    }

    @Test
    void participationGuardsAndCrossCreatorIdorIsolationAreStrictlyEnforced() throws Exception {
        provisionAdmin();
        Cookie adminSession = enrollAdminMfa(loginAdminStep1());
        Cookie creatorASession = loginStudent("creator-a@example.invalid", "Creator A");
        Cookie studentBSession = loginStudent("student-b@example.invalid", "Student B");
        User creatorA = userRepository.findByEmail("creator-a@example.invalid").orElseThrow();
        User studentB = userRepository.findByEmail("student-b@example.invalid").orElseThrow();

        // Grant test credit to Creator A (SIMULATED mode)
        Cookie xsrf = fetchCsrfCookie();
        mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetUserId": %d,
                                  "amountVnd": 500000,
                                  "reason": "Seed credit for S3-05 dashboard IT",
                                  "idempotencyKey": "seed-%s"
                                }
                                """.formatted(creatorA.getId(), UUID.randomUUID())))
                .andExpect(status().isOk());

        // Creator A creates & gets approved one ACTIVE survey (10 responses, S tier)
        Long activeSurveyA = createApprovedSurveyWithHold(
                creatorASession, adminSession,
                "Khảo sát CNTT của Creator A",
                "CNTT", "Kỹ thuật phần mềm", 3,
                5, 10, "CODE-CREATOR-A"
        );

        // Creator A also has one DRAFT survey and one PAUSED survey
        Long draftSurveyA = insertSurvey(
                creatorA.getId(), null, "Bản nháp riêng Creator A", "DRAFT",
                5, 10, 0, 5000, 3500, "S", null, null, null, null,
                Instant.now().plus(Duration.ofDays(3)), null, "CODE-DRAFT-A"
        );
        Long pausedSurveyA = insertSurvey(
                creatorA.getId(), null, "Tạm dừng Creator A", "PAUSED",
                5, 10, 0, 5000, 3500, "S", null, null, null, null,
                Instant.now().plus(Duration.ofDays(3)), Instant.now(), "CODE-PAUSED-A"
        );
        Long expiredSurveyA = insertSurvey(
                creatorA.getId(), null, "Hết hạn Creator A", "ACTIVE",
                5, 10, 0, 5000, 3500, "S", null, null, null, null,
                Instant.now().minus(Duration.ofMinutes(5)), Instant.now().minus(Duration.ofDays(1)), "CODE-EXP-A"
        );

        // 1. Cross-creator IDOR: Student B CANNOT view Creator A's operational detail (even ACTIVE)
        mvc.perform(get("/api/surveys/creator/surveys/" + activeSurveyA).cookie(studentBSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // 2. Even verified ADMIN receives 403 on owner-only creator detail
        mvc.perform(get("/api/surveys/creator/surveys/" + activeSurveyA).cookie(adminSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // 3. Cross-creator IDOR: Student B CANNOT spoof ?creatorId=creatorA on dashboard or /mine
        mvc.perform(get("/api/surveys/creator/dashboard?creatorId=" + creatorA.getId()).cookie(studentBSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mvc.perform(get("/api/surveys/mine?creatorId=" + creatorA.getId()).cookie(studentBSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // 4. Student B's own dashboard contains zero data from Creator A
        mvc.perform(get("/api/surveys/creator/dashboard").cookie(studentBSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.totalSurveys").value(0))
                .andExpect(jsonPath("$.data.summary.walletAvailableBalanceVnd").value(0))
                .andExpect(jsonPath("$.data.summary.totalActiveHoldRemainingVnd").value(0))
                .andExpect(jsonPath("$.data.surveys.totalElements").value(0));

        // 5. Creator A's dashboard accurately reflects KPIs, wallet balance, active hold, and owner secret code
        MvcResult dashRes = mvc.perform(get("/api/surveys/creator/dashboard?status=ACTIVE").cookie(creatorASession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.totalSurveys").value(4))
                .andExpect(jsonPath("$.data.summary.draftCount").value(1))
                .andExpect(jsonPath("$.data.summary.activeCount").value(2))
                .andExpect(jsonPath("$.data.summary.pausedCount").value(1))
                .andExpect(jsonPath("$.data.summary.publishedTargetResponses").value(30))
                .andExpect(jsonPath("$.data.surveys.totalElements").value(2))
                .andReturn();
        // Independent expected values from V7 pricing v1 (S tier: P = 5,000 VND, bps = 6,000 => R = 3,000, F = 2,000, N = 10 => budget = 50,000)
        final long expectedPricePerResponse = 5_000L;
        final long expectedRewardPerResponse = 3_000L;
        final long expectedPlatformFee = 2_000L;
        final long expectedHoldTotal = 50_000L;
        final long expectedAvailableAfterHold = 450_000L;

        JsonNode dashData = objectMapper.readTree(dashRes.getResponse().getContentAsString()).path("data");
        long available = dashData.path("summary").path("walletAvailableBalanceVnd").asLong();
        long pending = dashData.path("summary").path("walletPendingBalanceVnd").asLong();
        long holdRemaining = dashData.path("summary").path("totalActiveHoldRemainingVnd").asLong();
        assertThat(available).isEqualTo(expectedAvailableAfterHold);
        assertThat(pending).isEqualTo(expectedHoldTotal);
        assertThat(holdRemaining).isEqualTo(expectedHoldTotal);

        mvc.perform(get("/api/surveys/creator/surveys/" + activeSurveyA).cookie(creatorASession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approvalHoldId").isNumber())
                .andExpect(jsonPath("$.data.holdStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.holdRemainingVnd").value(expectedHoldTotal))
                .andExpect(jsonPath("$.data.secretCompletionCode").value("CODE-CREATOR-A"));

        // 6. Hardened POST /api/surveys/{id}/submit guards
        // Draft / paused -> 409 SURVEY_NOT_ACTIVE
        mvc.perform(post("/api/surveys/" + draftSurveyA + "/submit")
                        .cookie(xsrf, studentBSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(studentB.getId()))
                        .param("completionCode", "CODE-DRAFT-A")
                        .param("durationSeconds", "200"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_ACTIVE"));

        mvc.perform(post("/api/surveys/" + pausedSurveyA + "/submit")
                        .cookie(xsrf, studentBSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(studentB.getId()))
                        .param("completionCode", "CODE-PAUSED-A")
                        .param("durationSeconds", "200"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_ACTIVE"));

        // Expired -> 409 SURVEY_DEADLINE_PASSED
        mvc.perform(post("/api/surveys/" + expiredSurveyA + "/submit")
                        .cookie(xsrf, studentBSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(studentB.getId()))
                        .param("completionCode", "CODE-EXP-A")
                        .param("durationSeconds", "200"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_DEADLINE_PASSED"));

        // Creator self-submit -> 403 CREATOR_CANNOT_PARTICIPATE
        mvc.perform(post("/api/surveys/" + activeSurveyA + "/submit")
                        .cookie(xsrf, creatorASession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(creatorA.getId()))
                        .param("completionCode", "CODE-CREATOR-A")
                        .param("durationSeconds", "200"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CREATOR_CANNOT_PARTICIPATE"));

        // Incomplete self-declared profile -> 403 PROFILE_INCOMPLETE_FOR_TARGETING
        mvc.perform(post("/api/surveys/" + activeSurveyA + "/submit")
                        .cookie(xsrf, studentBSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(studentB.getId()))
                        .param("completionCode", "CODE-CREATOR-A")
                        .param("durationSeconds", "200"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PROFILE_INCOMPLETE_FOR_TARGETING"));

        // Mismatched self-declared profile -> 403 TARGET_CRITERIA_NOT_MET
        studentB.setFacultyName("Khoa Hóa");
        studentB.setMajorName("Sư phạm Hóa");
        studentB.setAcademicYear(1);
        userRepository.saveAndFlush(studentB);

        mvc.perform(post("/api/surveys/" + activeSurveyA + "/submit")
                        .cookie(xsrf, studentBSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(studentB.getId()))
                        .param("completionCode", "CODE-CREATOR-A")
                        .param("durationSeconds", "200"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TARGET_CRITERIA_NOT_MET"));

        // 7. M1/R2-m1: null/blank completion code and missing hold fail closed
        Long noCodeSurvey = insertSurvey(
                creatorA.getId(), null, "Khảo sát thiếu mã hoàn thành", "ACTIVE",
                5, 10, 0, 5000, 3000, "S", null, null, null, null,
                Instant.now().plus(Duration.ofDays(3)), Instant.now().minus(Duration.ofHours(1)), null
        );
        mvc.perform(post("/api/surveys/" + noCodeSurvey + "/submit")
                        .cookie(xsrf, studentBSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(studentB.getId()))
                        .param("completionCode", "")
                        .param("durationSeconds", "200"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("COMPLETION_CODE_NOT_CONFIGURED"));

        Long noHoldSurvey = insertSurvey(
                creatorA.getId(), null, "Khảo sát thiếu hold", "ACTIVE",
                5, 10, 0, 5000, 3000, "S", null, null, null, null,
                Instant.now().plus(Duration.ofDays(3)), Instant.now().minus(Duration.ofHours(1)), "VALID-NO-HOLD"
        );
        mvc.perform(post("/api/surveys/" + noHoldSurvey + "/submit")
                        .cookie(xsrf, studentBSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(studentB.getId()))
                        .param("completionCode", "VALID-NO-HOLD")
                        .param("durationSeconds", "200"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_HOLD_NOT_CONFIGURED"));

        // 8. R2-M1/M2: Eligible student blank code -> 400; concurrent duplicate submits -> exactly one 200 and one 409 ALREADY_SUBMITTED
        studentB.setFacultyName("CNTT");
        studentB.setMajorName("Kỹ thuật phần mềm");
        studentB.setAcademicYear(3);
        userRepository.saveAndFlush(studentB);

        mvc.perform(post("/api/surveys/" + activeSurveyA + "/submit")
                        .cookie(xsrf, studentBSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(studentB.getId()))
                        .param("completionCode", "   ")
                        .param("durationSeconds", "200"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_COMPLETION_CODE"));

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String[]> f1 = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                MvcResult res = mvc.perform(post("/api/surveys/" + activeSurveyA + "/submit")
                                .cookie(xsrf, studentBSession)
                                .header("X-XSRF-TOKEN", xsrf.getValue())
                                .param("studentId", String.valueOf(studentB.getId()))
                                .param("completionCode", "code-creator-a")
                                .param("durationSeconds", "200"))
                        .andReturn();
                JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString());
                return new String[] { String.valueOf(res.getResponse().getStatus()), body.path("errorCode").asText("") };
            });
            Future<String[]> f2 = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                MvcResult res = mvc.perform(post("/api/surveys/" + activeSurveyA + "/submit")
                                .cookie(xsrf, studentBSession)
                                .header("X-XSRF-TOKEN", xsrf.getValue())
                                .param("studentId", String.valueOf(studentB.getId()))
                                .param("completionCode", "CODE-CREATOR-A")
                                .param("durationSeconds", "200"))
                        .andReturn();
                JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString());
                return new String[] { String.valueOf(res.getResponse().getStatus()), body.path("errorCode").asText("") };
            });
            List<String[]> results = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            List<String> okResults = results.stream().filter(r -> "200".equals(r[0])).map(r -> r[0]).toList();
            List<String[]> conflictResults = results.stream().filter(r -> "409".equals(r[0])).toList();
            assertThat(okResults).hasSize(1);
            assertThat(conflictResults).hasSize(1);
            assertThat(conflictResults.get(0)[1]).isEqualTo("ALREADY_SUBMITTED");
        } finally {
            pool.shutdownNow();
        }

        // Verify double-entry reconciliation: creator pending_balance == hold.remaining_vnd == 50,000 - 5,000 = 45,000
        Long studentBalance = jdbc.queryForObject(
                "SELECT available_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'",
                Long.class,
                studentB.getId()
        );
        assertThat(studentBalance).isEqualTo(expectedRewardPerResponse);

        Long creatorPendingAfter = jdbc.queryForObject(
                "SELECT pending_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'",
                Long.class,
                creatorA.getId()
        );
        Long updatedHoldRemaining = jdbc.queryForObject(
                "SELECT wh.remaining_vnd FROM wallet_holds wh JOIN surveys s ON s.approval_hold_id = wh.id WHERE s.id = ?",
                Long.class,
                activeSurveyA
        );
        assertThat(creatorPendingAfter).isEqualTo(expectedHoldTotal - expectedPricePerResponse);
        assertThat(updatedHoldRemaining).isEqualTo(expectedHoldTotal - expectedPricePerResponse);

        Integer currentResponses = jdbc.queryForObject(
                "SELECT current_responses FROM surveys WHERE id = ?",
                Integer.class,
                activeSurveyA
        );
        assertThat(currentResponses).isEqualTo(1);

        Long platformRevenue = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE survey_id = ? AND account_code = 'platform_revenue' AND direction = 'CREDIT'",
                Long.class,
                activeSurveyA
        );
        assertThat(platformRevenue).isEqualTo(expectedPlatformFee);

        String storedCode = jdbc.queryForObject(
                "SELECT completion_code FROM submissions WHERE survey_id = ? AND student_id = ?",
                String.class,
                activeSurveyA,
                studentB.getId()
        );
        assertThat(storedCode).isEqualTo("[VERIFIED]");

        // R3-M1: Hold-backed EVENT_REWARD journal cannot be directly reversed via admin /reverse endpoint
        Long rewardJournalId = jdbc.queryForObject(
                """
                SELECT j.id FROM ledger_journals j
                JOIN ledger_entries e ON e.journal_id = j.id
                WHERE j.event_type = 'REWARD' AND e.survey_id = ? AND e.account_code = 'survey_free'
                LIMIT 1
                """,
                Long.class,
                activeSurveyA
        );
        Long journalCountBeforeRev = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals", Long.class);
        mvc.perform(post("/api/admin/ledger/journals/" + rewardJournalId + "/reverse")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Attempt reverse hold-backed reward\",\"idempotencyKey\":\"rev-hold-reward-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("HOLD_REWARD_NOT_REVERSIBLE"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals", Long.class)).isEqualTo(journalCountBeforeRev);
        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, studentB.getId()))
                .isEqualTo(expectedRewardPerResponse);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, creatorA.getId()))
                .isEqualTo(expectedHoldTotal - expectedPricePerResponse);
        assertThat(jdbc.queryForObject("SELECT wh.remaining_vnd FROM wallet_holds wh JOIN surveys s ON s.approval_hold_id = wh.id WHERE s.id = ?", Long.class, activeSurveyA))
                .isEqualTo(expectedHoldTotal - expectedPricePerResponse);

        // Subsequent duplicate submission explicitly returns 409 ALREADY_SUBMITTED
        mvc.perform(post("/api/surveys/" + activeSurveyA + "/submit")
                        .cookie(xsrf, studentBSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(studentB.getId()))
                        .param("completionCode", "CODE-CREATOR-A")
                        .param("durationSeconds", "200"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ALREADY_SUBMITTED"));

        // NFD Vietnamese search query still matches NFC-stored title (m5)
        mvc.perform(get("/api/surveys/catalog")
                        .param("search", "kha\u0309o sa\u0301t cntt")
                        .cookie(studentBSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(activeSurveyA));

        // Exhaust remaining 9 slots -> survey becomes COMPLETED, hold becomes SETTLED (remaining_vnd == 0), pending_balance == 0
        for (int slot = 2; slot <= 10; slot++) {
            String email = "student-slot-" + slot + "@example.invalid";
            Cookie slotSession = loginStudent(email, "Slot Student " + slot);
            User slotUser = userRepository.findByEmail(email).orElseThrow();
            slotUser.setFacultyName("CNTT");
            slotUser.setMajorName("Kỹ thuật phần mềm");
            slotUser.setAcademicYear(3);
            userRepository.saveAndFlush(slotUser);

            mvc.perform(post("/api/surveys/" + activeSurveyA + "/submit")
                            .cookie(xsrf, slotSession)
                            .header("X-XSRF-TOKEN", xsrf.getValue())
                            .param("studentId", String.valueOf(slotUser.getId()))
                            .param("completionCode", "CODE-CREATOR-A")
                            .param("durationSeconds", "200"))
                    .andExpect(status().isOk());
        }

        assertThat(jdbc.queryForObject("SELECT status FROM surveys WHERE id = ?", String.class, activeSurveyA))
                .isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT current_responses FROM surveys WHERE id = ?", Integer.class, activeSurveyA))
                .isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT wh.status FROM wallet_holds wh JOIN surveys s ON s.approval_hold_id = wh.id WHERE s.id = ?", String.class, activeSurveyA))
                .isEqualTo("SETTLED");
        assertThat(jdbc.queryForObject("SELECT wh.remaining_vnd FROM wallet_holds wh JOIN surveys s ON s.approval_hold_id = wh.id WHERE s.id = ?", Long.class, activeSurveyA))
                .isEqualTo(0L);
        assertThat(jdbc.queryForObject("SELECT pending_balance FROM wallets WHERE user_id = ? AND book_code = 'SIMULATED'", Long.class, creatorA.getId()))
                .isEqualTo(0L);
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(amount_vnd), 0) FROM ledger_entries WHERE survey_id = ? AND account_code = 'platform_revenue' AND direction = 'CREDIT'", Long.class, activeSurveyA))
                .isEqualTo(20_000L);

        // 11th eligible student cannot submit once COMPLETED
        Cookie lateSession = loginStudent("student-slot-11@example.invalid", "Late Student");
        User lateUser = userRepository.findByEmail("student-slot-11@example.invalid").orElseThrow();
        lateUser.setFacultyName("CNTT");
        lateUser.setMajorName("Kỹ thuật phần mềm");
        lateUser.setAcademicYear(3);
        userRepository.saveAndFlush(lateUser);
        mvc.perform(post("/api/surveys/" + activeSurveyA + "/submit")
                        .cookie(xsrf, lateSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .param("studentId", String.valueOf(lateUser.getId()))
                        .param("completionCode", "CODE-CREATOR-A")
                        .param("durationSeconds", "200"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SURVEY_NOT_ACTIVE"));
    }
}
