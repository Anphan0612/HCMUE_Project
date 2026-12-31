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
import org.springframework.dao.DataAccessException;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.hcmue.nckh.admin.TotpCryptoService;
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;
import vn.edu.hcmue.nckh.wallet.WalletService;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S3-02 PostgreSQL 16 integration tests covering:
 * - DB immutability triggers blocking UPDATE/DELETE on ledger_journals, ledger_entries, transactions
 * - Non-negative wallet balance CHECK constraint
 * - RBAC/MFA/CSRF/fractional-JSON/self-topup-disabled boundaries
 * - Idempotent test-credit grant with replay, conflict, and audit_logs verification
 * - Compensating reversal entries, single-reversal enforcement, and negative-balance rejection
 * - Concurrent holdBudget and concurrent idempotent test-credit on real PostgreSQL 16
 * - Atomic rollback across wallets, holds, ledger journals/entries, and transactions
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.auth.allowed-email-domains=example.invalid",
        "spring.mail.host=mailpit.invalid",
        "app.mail.allowlist-enabled=false",
        "app.otp.resend-cooldown-seconds=0",
        "app.wallet.release-mode=SIMULATED",
        "app.wallet.test-credit-enabled=true"
})
class ImmutableLedgerPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String ADMIN_EMAIL = "ledger-admin@example.invalid";
    private static final String ADMIN_PASSWORD = "LedgerAdminPass#2026!";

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
    private WalletService walletService;

    @Autowired
    private PlatformTransactionManager transactionManager;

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
        admin.setFullName("Ledger Admin");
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

    private JsonNode grantTestCredit(Cookie adminSession, Cookie xsrf, long targetUserId, long amountVnd, String reason, String key) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "targetUserId", targetUserId,
                "amountVnd", amountVnd,
                "reason", reason,
                "idempotencyKey", key
        ));
        MvcResult res = mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
    }

    @Test
    void databaseTriggersBlockUpdateAndDeleteOnLedgerAndTransactions() throws Exception {
        loginStudent("immut-student@example.invalid", "Immutable Student");
        User student = userRepository.findByEmail("immut-student@example.invalid").orElseThrow();
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        JsonNode journal = grantTestCredit(adminSession, xsrf, student.getId(), 100_000L, "Trigger test credit", "idem-trigger-1");
        long journalId = journal.get("id").asLong();

        assertThatThrownBy(() -> jdbc.update("UPDATE ledger_journals SET description = 'tampered' WHERE id = ?", journalId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("LEDGER_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM ledger_journals WHERE id = ?", journalId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("LEDGER_IMMUTABLE");

        assertThatThrownBy(() -> jdbc.update("UPDATE ledger_entries SET amount_vnd = 1 WHERE journal_id = ?", journalId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("LEDGER_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM ledger_entries WHERE journal_id = ?", journalId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("LEDGER_IMMUTABLE");

        assertThatThrownBy(() -> jdbc.update("UPDATE transactions SET amount = 1"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("LEDGER_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM transactions"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("LEDGER_IMMUTABLE");

        assertThatThrownBy(() -> jdbc.update("UPDATE wallets SET available_balance = -1 WHERE user_id = ?", student.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);

        // V8 reversal-link CHECK constraints & wallet_holds UNIQUE(journal_id)
        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO ledger_journals (book_code, currency_code, event_type, reference_code, reverses_journal_id)
                VALUES ('SIMULATED', 'VND', 'COMPENSATING_REVERSAL', 'REV-BAD-NULL', NULL)
                """
        )).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO ledger_journals (book_code, currency_code, event_type, reference_code, reverses_journal_id)
                VALUES ('SIMULATED', 'VND', 'TEST_CREDIT', 'CR-BAD-LINK', ?)
                """,
                journalId
        )).isInstanceOf(DataIntegrityViolationException.class);

        walletService.holdBudget(student.getId(), 50_000L, "Unique Hold Journal Survey");
        Map<String, Object> holdRow = jdbc.queryForMap("SELECT wallet_id, journal_id FROM wallet_holds LIMIT 1");
        assertThatThrownBy(() -> jdbc.update(
                """
                INSERT INTO wallet_holds (book_code, wallet_id, journal_id, reference_code, amount_vnd, remaining_vnd, status)
                VALUES ('SIMULATED', ?, ?, 'HOLD-DUP-JOURNAL', 50000, 50000, 'ACTIVE')
                """,
                holdRow.get("wallet_id"),
                holdRow.get("journal_id")
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void testCreditEnforcesRbacMfaCsrfIdempotencyAuditAndDisablesSelfTopup() throws Exception {
        Cookie studentSession = loginStudent("rbac-ledger@example.invalid", "RBAC Ledger Student");
        User student = userRepository.findByEmail("rbac-ledger@example.invalid").orElseThrow();
        Cookie xsrf = fetchCsrfCookie();

        // Unauthenticated -> 401
        mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUserId\":1,\"amountVnd\":10000,\"reason\":\"No auth\",\"idempotencyKey\":\"k1\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // Student calling admin endpoint -> 403 ACCESS_DENIED
        mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUserId\":" + student.getId() + ",\"amountVnd\":10000,\"reason\":\"Self grant\",\"idempotencyKey\":\"k2\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Student self-topup disabled -> 403 SELF_TOPUP_DISABLED
        mvc.perform(post("/api/wallet/" + student.getId() + "/topup?amount=50000")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SELF_TOPUP_DISABLED"));

        // MFA-pending admin -> 403 MFA_REQUIRED
        User admin = provisionAdmin();
        Cookie pendingSession = loginAdminStep1();
        mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf, pendingSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUserId\":" + student.getId() + ",\"amountVnd\":10000,\"reason\":\"Pending MFA\",\"idempotencyKey\":\"k3\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("MFA_REQUIRED"));

        // Verified admin without CSRF -> 403 CSRF_TOKEN_INVALID
        Cookie adminSession = enrollAndVerifyAdmin();
        mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf, adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUserId\":" + student.getId() + ",\"amountVnd\":10000,\"reason\":\"No CSRF\",\"idempotencyKey\":\"k4\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // Fractional JSON amount -> 400 INVALID_JSON_PAYLOAD
        mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUserId\":" + student.getId() + ",\"amountVnd\":50000.5,\"reason\":\"Float amount\",\"idempotencyKey\":\"k5\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_JSON_PAYLOAD"));

        // Valid grant -> 200, balanced double-entry + per-line checks + audit_logs
        JsonNode first = grantTestCredit(adminSession, xsrf, student.getId(), 500_000L, "Sprint 3 test funding", "idem-credit-1");
        assertThat(first.get("bookCode").asText()).isEqualTo("SIMULATED");
        assertThat(first.get("eventType").asText()).isEqualTo("TEST_CREDIT");
        assertThat(first.get("referenceCode").asText()).startsWith("SIM-CR-");
        assertThat(first.get("totalAmountVnd").asLong()).isEqualTo(500_000L);
        assertThat(first.get("entries")).hasSize(2);
        long debitSum = 0L;
        long creditSum = 0L;
        for (JsonNode entry : first.get("entries")) {
            String dir = entry.get("direction").asText();
            long amt = entry.get("amountVnd").asLong();
            if ("DEBIT".equals(dir)) {
                assertThat(entry.get("accountCode").asText()).isEqualTo("mock_cash_source");
                debitSum += amt;
            } else {
                assertThat(dir).isEqualTo("CREDIT");
                assertThat(entry.get("accountCode").asText()).isEqualTo("creator_available");
                assertThat(entry.get("balanceAfterVnd").asLong()).isEqualTo(500_000L);
                creditSum += amt;
            }
        }
        assertThat(debitSum).isEqualTo(500_000L).isEqualTo(creditSum);

        Map<String, Object> auditRow = jdbc.queryForMap(
                "SELECT actor_user_id, target_user_id, client_ip, metadata_json FROM audit_logs WHERE action = 'TEST_BALANCE_GRANTED'"
        );
        assertThat(((Number) auditRow.get("actor_user_id")).longValue()).isEqualTo(admin.getId());
        assertThat(((Number) auditRow.get("target_user_id")).longValue()).isEqualTo(student.getId());
        assertThat((String) auditRow.get("client_ip")).isNotBlank();
        JsonNode meta = objectMapper.readTree((String) auditRow.get("metadata_json"));
        assertThat(meta.get("amountVnd").asLong()).isEqualTo(500_000L);
        assertThat(meta.get("idempotencyKey").asText()).isEqualTo("idem-credit-1");

        // Idempotent replay with same key & payload returns same journal without second credit
        JsonNode replay = grantTestCredit(adminSession, xsrf, student.getId(), 500_000L, "Sprint 3 test funding", "idem-credit-1");
        assertThat(replay.get("id").asLong()).isEqualTo(first.get("id").asLong());
        assertThat(replay.get("referenceCode").asText()).isEqualTo(first.get("referenceCode").asText());

        // Same key with DIFFERENT payload -> 409 IDEMPOTENCY_CONFLICT
        mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUserId\":" + student.getId() + ",\"amountVnd\":600000,\"reason\":\"Conflict test\",\"idempotencyKey\":\"idem-credit-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        // Student GET /api/wallet/me returns DTO (no admin email/actor leak)
        mvc.perform(get("/api/wallet/me").cookie(studentSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bookCode").value("SIMULATED"))
                .andExpect(jsonPath("$.data.releaseMode").value("SIMULATED"))
                .andExpect(jsonPath("$.data.availableBalance").value(500000))
                .andExpect(jsonPath("$.data.recentTransactions[0].type").value("TEST_CREDIT"))
                .andExpect(jsonPath("$.data.actorEmail").doesNotExist());
    }

    @Test
    void compensatingReversalPostsMirroredEntriesPreventsDoubleReverseAndBlocksNegativeBalance() throws Exception {
        loginStudent("rev-student@example.invalid", "Reversal Student");
        User student = userRepository.findByEmail("rev-student@example.invalid").orElseThrow();
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        // 1. Grant 200k then reverse it cleanly
        JsonNode credit1 = grantTestCredit(adminSession, xsrf, student.getId(), 200_000L, "Wrong amount credit", "idem-rev-c1");
        long credit1Id = credit1.get("id").asLong();

        MvcResult revRes = mvc.perform(post("/api/admin/ledger/journals/" + credit1Id + "/reverse")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Undo wrong test credit\",\"idempotencyKey\":\"idem-rev-op1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eventType").value("COMPENSATING_REVERSAL"))
                .andExpect(jsonPath("$.data.reversesJournalId").value(credit1Id))
                .andReturn();
        long reversalId = objectMapper.readTree(revRes.getResponse().getContentAsString()).at("/data/id").asLong();

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, student.getId()))
                .isZero();
        Map<String, Object> revAudit = jdbc.queryForMap(
                "SELECT metadata_json FROM audit_logs WHERE action = 'LEDGER_JOURNAL_REVERSED'"
        );
        JsonNode revMeta = objectMapper.readTree((String) revAudit.get("metadata_json"));
        assertThat(revMeta.get("originalJournalId").asLong()).isEqualTo(credit1Id);
        assertThat(revMeta.get("reversalJournalId").asLong()).isEqualTo(reversalId);
        assertThat(revMeta.get("amountVnd").asLong()).isEqualTo(200_000L);
        assertThat(revMeta.get("originalReferenceCode").asText()).isEqualTo(credit1.get("referenceCode").asText());
        assertThat(revMeta.get("reversalReferenceCode").asText()).isNotBlank();

        // Second reversal -> 409 JOURNAL_ALREADY_REVERSED; reversing reversal -> 409 CANNOT_REVERSE_REVERSAL
        mvc.perform(post("/api/admin/ledger/journals/" + credit1Id + "/reverse")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Duplicate reverse\",\"idempotencyKey\":\"idem-rev-op2\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("JOURNAL_ALREADY_REVERSED"));

        mvc.perform(post("/api/admin/ledger/journals/" + reversalId + "/reverse")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Reverse a reversal\",\"idempotencyKey\":\"idem-rev-op3\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("CANNOT_REVERSE_REVERSAL"));

        // 2. Grant 200k and hold 120k -> reversing 200k credit fails with 409 INSUFFICIENT_FUNDS_FOR_REVERSAL
        JsonNode credit2 = grantTestCredit(adminSession, xsrf, student.getId(), 200_000L, "Seed for hold test", "idem-rev-c2");
        walletService.holdBudget(student.getId(), 120_000L, "Hold Test Survey");
        Long holdJournalId = jdbc.queryForObject(
                "SELECT id FROM ledger_journals WHERE event_type = 'HOLD_BUDGET' ORDER BY id DESC LIMIT 1",
                Long.class
        );

        mvc.perform(post("/api/admin/ledger/journals/" + credit2.get("id").asLong() + "/reverse")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Should fail negative balance\",\"idempotencyKey\":\"idem-rev-op4\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_FUNDS_FOR_REVERSAL"));

        // Reversing HOLD_BUDGET releases hold cleanly and restores available=200k, pending=0
        mvc.perform(post("/api/admin/ledger/journals/" + holdJournalId + "/reverse")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Release unused hold\",\"idempotencyKey\":\"idem-rev-op5\"}"))
                .andExpect(status().isOk());

        Map<String, Object> wallet = jdbc.queryForMap(
                "SELECT available_balance, pending_balance FROM wallets WHERE user_id = ?",
                student.getId()
        );
        assertThat(((Number) wallet.get("available_balance")).longValue()).isEqualTo(200_000L);
        assertThat(((Number) wallet.get("pending_balance")).longValue()).isZero();

        String holdStatus = jdbc.queryForObject("SELECT status FROM wallet_holds WHERE journal_id = ?", String.class, holdJournalId);
        assertThat(holdStatus).isEqualTo("RELEASED");
    }

    @Test
    void postgresqlConcurrencyPreventsNegativeBalanceAndDoubleTestCredit() throws Exception {
        loginStudent("conc-ledger@example.invalid", "Concurrency Student");
        User student = userRepository.findByEmail("conc-ledger@example.invalid").orElseThrow();
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        // 1. Two concurrent test-credit calls sharing the same idempotencyKey credit strictly ONCE
        CyclicBarrier creditBarrier = new CyclicBarrier(2);
        String samePayload = objectMapper.writeValueAsString(Map.of(
                "targetUserId", student.getId(),
                "amountVnd", 100_000L,
                "reason", "Concurrent idempotent grant",
                "idempotencyKey", "idem-conc-credit"
        ));

        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<JsonNode> call = () -> {
                creditBarrier.await(5, TimeUnit.SECONDS);
                MvcResult res = mvc.perform(post("/api/admin/wallet/test-credit")
                                .cookie(xsrf, adminSession)
                                .header("X-XSRF-TOKEN", xsrf.getValue())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(samePayload))
                        .andExpect(status().isOk())
                        .andReturn();
                return objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
            };
            Future<JsonNode> f1 = pool.submit(call);
            Future<JsonNode> f2 = pool.submit(call);
            JsonNode j1 = f1.get(15, TimeUnit.SECONDS);
            JsonNode j2 = f2.get(15, TimeUnit.SECONDS);
            assertThat(j1.get("referenceCode").asText()).isEqualTo(j2.get("referenceCode").asText());
        }

        assertThat(jdbc.queryForObject("SELECT available_balance FROM wallets WHERE user_id = ?", Long.class, student.getId()))
                .isEqualTo(100_000L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals WHERE event_type = 'TEST_CREDIT'", Integer.class))
                .isEqualTo(1);

        // 2. Two concurrent holdBudget(80k) calls against 100k balance: strictly ONE succeeds
        CyclicBarrier holdBarrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> holdCall = () -> {
                holdBarrier.await(5, TimeUnit.SECONDS);
                try {
                    walletService.holdBudget(student.getId(), 80_000L, "Race Hold Survey");
                    return true;
                } catch (BusinessException ex) {
                    assertThat(ex.getErrorCode()).isEqualTo("INSUFFICIENT_FUNDS");
                    return false;
                }
            };
            Future<Boolean> h1 = pool.submit(holdCall);
            Future<Boolean> h2 = pool.submit(holdCall);
            int successes = (h1.get(15, TimeUnit.SECONDS) ? 1 : 0) + (h2.get(15, TimeUnit.SECONDS) ? 1 : 0);
            assertThat(successes).isEqualTo(1);
        }

        Map<String, Object> finalWallet = jdbc.queryForMap(
                "SELECT available_balance, pending_balance FROM wallets WHERE user_id = ?",
                student.getId()
        );
        assertThat(((Number) finalWallet.get("available_balance")).longValue()).isEqualTo(20_000L);
        assertThat(((Number) finalWallet.get("pending_balance")).longValue()).isEqualTo(80_000L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wallet_holds WHERE status = 'ACTIVE'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void midTransactionFailureRollsBackWalletHoldAndLedgerAtomically() throws Exception {
        loginStudent("rb-ledger@example.invalid", "Rollback Student");
        User student = userRepository.findByEmail("rb-ledger@example.invalid").orElseThrow();
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        grantTestCredit(adminSession, xsrf, student.getId(), 100_000L, "Seed for rollback", "idem-rb-seed");

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            walletService.holdBudget(student.getId(), 60_000L, "Will Rollback");
            throw new IllegalStateException("Simulated mid-tx failure");
        })).isInstanceOf(IllegalStateException.class);

        Map<String, Object> wallet = jdbc.queryForMap(
                "SELECT available_balance, pending_balance FROM wallets WHERE user_id = ?",
                student.getId()
        );
        assertThat(((Number) wallet.get("available_balance")).longValue()).isEqualTo(100_000L);
        assertThat(((Number) wallet.get("pending_balance")).longValue()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wallet_holds", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals WHERE event_type = 'HOLD_BUDGET'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transactions WHERE type = 'HOLD_BUDGET'", Integer.class)).isZero();
    }

    @Test
    void withdrawalAndRewardLifecycleWithMaskingIdempotencyAndReversal() throws Exception {
        Cookie studentSession = loginStudent("wd-student@example.invalid", "Withdraw Student");
        User student = userRepository.findByEmail("wd-student@example.invalid").orElseThrow();
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        // 1. rewardStudent adds available + totalEarned with balanced DEBIT/CREDIT
        walletService.rewardStudent(student.getId(), 80_000L, "Reward Survey");
        Map<String, Object> afterReward = jdbc.queryForMap(
                "SELECT available_balance, total_earned FROM wallets WHERE user_id = ?",
                student.getId()
        );
        assertThat(((Number) afterReward.get("available_balance")).longValue()).isEqualTo(80_000L);
        assertThat(((Number) afterReward.get("total_earned")).longValue()).isEqualTo(80_000L);

        // 2. Withdrawal JSON body validations
        mvc.perform(post("/api/wallet/" + student.getId() + "/withdraw")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountVnd\":20000,\"bankInfo\":\"VCB-0123456789\",\"idempotencyKey\":\"wd-min\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MIN_WITHDRAWAL_30K"));

        mvc.perform(post("/api/wallet/" + student.getId() + "/withdraw")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountVnd\":90000,\"bankInfo\":\"VCB-0123456789\",\"idempotencyKey\":\"wd-over\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_BALANCE"));

        mvc.perform(post("/api/wallet/" + student.getId() + "/withdraw")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountVnd\":30000.5,\"bankInfo\":\"VCB-0123456789\",\"idempotencyKey\":\"wd-frac\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_JSON_PAYLOAD"));

        // 3. Valid withdrawal, idempotent replay, conflict, and masked bankInfo
        mvc.perform(post("/api/wallet/" + student.getId() + "/withdraw")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountVnd\":50000,\"bankInfo\":\"VCB-0123456789\",\"idempotencyKey\":\"wd-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.availableBalance").value(30000))
                .andExpect(jsonPath("$.data.pendingBalance").value(50000));

        // Replay same key -> no double debit
        mvc.perform(post("/api/wallet/" + student.getId() + "/withdraw")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountVnd\":50000,\"bankInfo\":\"VCB-0123456789\",\"idempotencyKey\":\"wd-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.availableBalance").value(30000))
                .andExpect(jsonPath("$.data.pendingBalance").value(50000));

        // Conflict on same key with different amount
        mvc.perform(post("/api/wallet/" + student.getId() + "/withdraw")
                        .cookie(xsrf, studentSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountVnd\":60000,\"bankInfo\":\"VCB-0123456789\",\"idempotencyKey\":\"wd-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        String journalDesc = jdbc.queryForObject(
                "SELECT description FROM ledger_journals WHERE event_type = 'WITHDRAWAL_REQUEST'",
                String.class
        );
        String txDesc = jdbc.queryForObject(
                "SELECT description FROM transactions WHERE type = 'WITHDRAWAL'",
                String.class
        );
        assertThat(journalDesc).doesNotContain("VCB-0123456789").contains("***6789");
        assertThat(txDesc).doesNotContain("VCB-0123456789").contains("***6789");

        // 4. Reverse withdrawal then reverse reward -> wallet returns to 0/0/0
        Long wdJournalId = jdbc.queryForObject("SELECT id FROM ledger_journals WHERE event_type = 'WITHDRAWAL_REQUEST'", Long.class);
        Long rwJournalId = jdbc.queryForObject("SELECT id FROM ledger_journals WHERE event_type = 'REWARD'", Long.class);

        mvc.perform(post("/api/admin/ledger/journals/" + wdJournalId + "/reverse")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Cancel simulated withdrawal\",\"idempotencyKey\":\"rev-wd-1\"}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/admin/ledger/journals/" + rwJournalId + "/reverse")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Reverse mistaken reward\",\"idempotencyKey\":\"rev-rw-1\"}"))
                .andExpect(status().isOk());

        Map<String, Object> cleared = jdbc.queryForMap(
                "SELECT available_balance, pending_balance, total_earned FROM wallets WHERE user_id = ?",
                student.getId()
        );
        assertThat(((Number) cleared.get("available_balance")).longValue()).isZero();
        assertThat(((Number) cleared.get("pending_balance")).longValue()).isZero();
        assertThat(((Number) cleared.get("total_earned")).longValue()).isZero();
    }

    @Test
    void holdNotReversibleAndConcurrentReversalRace() throws Exception {
        loginStudent("race-rev@example.invalid", "Race Reversal Student");
        User student = userRepository.findByEmail("race-rev@example.invalid").orElseThrow();
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        Cookie xsrf = fetchCsrfCookie();

        // 1. Settled/partial hold cannot be reversed (409 HOLD_NOT_REVERSIBLE)
        grantTestCredit(adminSession, xsrf, student.getId(), 300_000L, "Seed race", "idem-race-seed");
        walletService.holdBudget(student.getId(), 100_000L, "Settled Hold Survey");
        Long holdJournalId = jdbc.queryForObject(
                "SELECT id FROM ledger_journals WHERE event_type = 'HOLD_BUDGET' LIMIT 1",
                Long.class
        );
        jdbc.update("UPDATE wallet_holds SET status = 'SETTLED', remaining_vnd = 0 WHERE journal_id = ?", holdJournalId);

        mvc.perform(post("/api/admin/ledger/journals/" + holdJournalId + "/reverse")
                        .cookie(xsrf, adminSession)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Try reversing settled hold\",\"idempotencyKey\":\"idem-settled-rev\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("HOLD_NOT_REVERSIBLE"));

        // 2. Concurrent reverseJournal race with DISTINCT idempotency keys on TEST_CREDIT
        JsonNode targetCredit = grantTestCredit(adminSession, xsrf, student.getId(), 50_000L, "Race reverse target", "idem-race-credit");
        long creditId = targetCredit.get("id").asLong();
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> r1 = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return mvc.perform(post("/api/admin/ledger/journals/" + creditId + "/reverse")
                                .cookie(xsrf, adminSession)
                                .header("X-XSRF-TOKEN", xsrf.getValue())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Concurrent reverse A\",\"idempotencyKey\":\"idem-crev-a\"}"))
                        .andReturn().getResponse().getStatus();
            };
            Callable<Integer> r2 = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return mvc.perform(post("/api/admin/ledger/journals/" + creditId + "/reverse")
                                .cookie(xsrf, adminSession)
                                .header("X-XSRF-TOKEN", xsrf.getValue())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Concurrent reverse B\",\"idempotencyKey\":\"idem-crev-b\"}"))
                        .andReturn().getResponse().getStatus();
            };
            Future<Integer> f1 = pool.submit(r1);
            Future<Integer> f2 = pool.submit(r2);
            List<Integer> statuses = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_journals WHERE reverses_journal_id = ?",
                Integer.class,
                creditId
        )).isEqualTo(1);
    }

    @Test
    void walletIdorAndAdminJournalListFiltering() throws Exception {
        Cookie sessionA = loginStudent("idor-a@example.invalid", "Student A");
        loginStudent("idor-b@example.invalid", "Student B");
        User userA = userRepository.findByEmail("idor-a@example.invalid").orElseThrow();
        User userB = userRepository.findByEmail("idor-b@example.invalid").orElseThrow();
        Cookie xsrf = fetchCsrfCookie();

        // Cross-user IDOR blocked on get/topup/withdraw
        mvc.perform(get("/api/wallet/" + userB.getId()).cookie(sessionA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
        mvc.perform(post("/api/wallet/" + userB.getId() + "/topup?amount=50000")
                        .cookie(xsrf, sessionA)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
        mvc.perform(post("/api/wallet/" + userB.getId() + "/withdraw")
                        .cookie(xsrf, sessionA)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountVnd\":50000,\"bankInfo\":\"VCB-99999999\",\"idempotencyKey\":\"idor-wd\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Admin journal listing filters & pagination
        provisionAdmin();
        Cookie adminSession = enrollAndVerifyAdmin();
        JsonNode jA = grantTestCredit(adminSession, xsrf, userA.getId(), 100_000L, "Filter A", "idem-flt-a");
        grantTestCredit(adminSession, xsrf, userB.getId(), 200_000L, "Filter B", "idem-flt-b");

        mvc.perform(get("/api/admin/ledger/journals")
                        .cookie(adminSession)
                        .param("userId", String.valueOf(userA.getId()))
                        .param("eventType", "TEST_CREDIT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].referenceCode").value(jA.get("referenceCode").asText()));

        mvc.perform(get("/api/admin/ledger/journals")
                        .cookie(adminSession)
                        .param("referenceCode", jA.get("referenceCode").asText()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        mvc.perform(get("/api/admin/ledger/journals")
                        .cookie(adminSession)
                        .param("page", "0")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.items.length()").value(1));
    }
}
