package vn.edu.hcmue.nckh.wallet;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.admin.AuditLogService;
import vn.edu.hcmue.nckh.admin.dto.PagedResponse;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.wallet.dto.AdminTestCreditRequest;
import vn.edu.hcmue.nckh.wallet.dto.LedgerEntryResponse;
import vn.edu.hcmue.nckh.wallet.dto.LedgerJournalResponse;
import vn.edu.hcmue.nckh.wallet.dto.LedgerReconciliationResponse;
import vn.edu.hcmue.nckh.wallet.dto.ReverseJournalRequest;
import vn.edu.hcmue.nckh.wallet.dto.WalletHoldResponse;
import vn.edu.hcmue.nckh.wallet.dto.WalletPendingBreakdown;
import vn.edu.hcmue.nckh.wallet.dto.WalletSummaryResponse;
import vn.edu.hcmue.nckh.wallet.dto.WalletTransactionResponse;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Immutable double-entry VND ledger and wallet/hold service (S3-02).
 *
 * Invariants:
 * - Zero floating-point arithmetic (pure long / BIGINT VND with exact overflow checks).
 * - Every journal strictly balances: SUM(DEBIT) == SUM(CREDIT).
 * - Canonical lock order: IDEM advisory lock -> REV advisory lock -> wallets (id ASC) -> wallet_holds.
 * - Corrections are performed solely via compensating reversal journals (DB triggers forbid UPDATE/DELETE).
 * - Test-balance grants fail closed unless releaseMode == SIMULATED and testCreditEnabled == true.
 */
@Service
public class LedgerService {

    public static final String BOOK_SIMULATED = "SIMULATED";
    public static final String CURRENCY_VND = "VND";
    public static final String SYSTEM_IDEMPOTENCY_PREFIX = "sys:";
    private static final String LEGACY_SYSTEM_HOLD_PREFIX = "survey-approval-hold:";

    public static final String DIRECTION_DEBIT = "DEBIT";
    public static final String DIRECTION_CREDIT = "CREDIT";

    public static final String ACCOUNT_MOCK_CASH_SOURCE = "mock_cash_source";
    public static final String ACCOUNT_CREATOR_AVAILABLE = "creator_available";
    public static final String ACCOUNT_SURVEY_FREE = "survey_free";
    public static final String ACCOUNT_ATTEMPT_RESERVED = "attempt_reserved";
    public static final String ACCOUNT_STUDENT_PENDING = "student_pending";
    public static final String ACCOUNT_DEFERRED_FEE = "deferred_fee";
    public static final String ACCOUNT_REJECTION_RESERVE = "rejection_reserve";
    public static final String ACCOUNT_STUDENT_AVAILABLE = "student_available";
    public static final String ACCOUNT_STUDENT_WITHDRAWING = "student_withdrawing";
    public static final String ACCOUNT_PLATFORM_REVENUE = "platform_revenue";

    public static final String EVENT_TEST_CREDIT = "TEST_CREDIT";
    public static final String EVENT_HOLD_BUDGET = "HOLD_BUDGET";
    public static final String EVENT_ATTEMPT_RESERVE = "ATTEMPT_RESERVE";
    public static final String EVENT_ATTEMPT_RELEASE = "ATTEMPT_RELEASE";
    public static final String EVENT_ATTEMPT_SUBMIT = "ATTEMPT_SUBMIT";
    public static final String EVENT_SUBMISSION_APPROVE = "SUBMISSION_APPROVE";
    public static final String EVENT_SUBMISSION_REJECT = "SUBMISSION_REJECT";
    public static final String EVENT_REWARD = "REWARD";
    public static final String EVENT_WITHDRAWAL_REQUEST = "WITHDRAWAL_REQUEST";
    public static final String EVENT_COMPENSATING_REVERSAL = "COMPENSATING_REVERSAL";

    public static final long MAX_TEST_CREDIT_VND = 100_000_000L;
    public static final long MIN_WITHDRAWAL_VND = 30_000L;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int RECENT_TX_LIMIT = 50;
    private static final int MIN_REASON_LENGTH = 3;
    private static final int MAX_REASON_LENGTH = 500;
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;

    private static final Set<String> VALID_DIRECTIONS = Set.of(DIRECTION_DEBIT, DIRECTION_CREDIT);

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final String releaseMode;
    private final boolean testCreditEnabled;
    private final SecureRandom secureRandom = new SecureRandom();

    public LedgerService(
            JdbcTemplate jdbcTemplate,
            AuditLogService auditLogService,
            ObjectMapper objectMapper,
            @Value("${app.wallet.release-mode:SIMULATED}") String releaseMode,
            @Value("${app.wallet.test-credit-enabled:false}") boolean testCreditEnabled
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
        this.releaseMode = releaseMode == null ? "" : releaseMode.trim().toUpperCase(Locale.ROOT);
        this.testCreditEnabled = testCreditEnabled;
    }

    public String getReleaseMode() {
        return releaseMode;
    }

    public boolean isTestCreditEnabled() {
        return testCreditEnabled;
    }

    public void assertSimulatedBookOnly(String bookCode) {
        if (!BOOK_SIMULATED.equals(bookCode)) {
            throw new BusinessException(
                    "Chế độ tiền thật chưa được kích hoạt (Gate B đóng). Mọi nghiệp vụ sổ cái hiện chỉ chạy trên sổ SIMULATED.",
                    HttpStatus.FORBIDDEN,
                    "SIMULATED_MODE_REQUIRED"
            );
        }
    }

    private void assertWalletBookMatches(WalletRow wallet, String expectedBook) {
        if (!expectedBook.equals(wallet.bookCode())) {
            throw new BusinessException(
                    "Ví không thuộc sổ cái " + expectedBook + ".",
                    HttpStatus.CONFLICT,
                    "WALLET_BOOK_MISMATCH"
            );
        }
    }

    public void assertSimulatedTestCreditAllowed() {
        assertSimulatedBookOnly(releaseMode);
        if (!testCreditEnabled) {
            throw new BusinessException(
                    "Công cụ cấp số dư thử nghiệm đang bị tắt trên môi trường này.",
                    HttpStatus.FORBIDDEN,
                    "TEST_CREDIT_DISABLED"
            );
        }
    }

    public long assertBalanced(List<LedgerEntrySpec> entries) {
        if (entries == null || entries.isEmpty()) {
            throw new IllegalStateException("Ledger journal must contain at least two balanced entries");
        }
        long debitTotal = 0L;
        long creditTotal = 0L;
        try {
            for (LedgerEntrySpec entry : entries) {
                if (entry == null || entry.amountVnd() <= 0L) {
                    throw new BusinessException(
                            "Số tiền bút toán sổ cái phải lớn hơn 0.",
                            HttpStatus.BAD_REQUEST,
                            "INVALID_AMOUNT"
                    );
                }
                if (!VALID_DIRECTIONS.contains(entry.direction())) {
                    throw new IllegalStateException("Invalid ledger entry direction: " + entry.direction());
                }
                if (DIRECTION_DEBIT.equals(entry.direction())) {
                    debitTotal = Math.addExact(debitTotal, entry.amountVnd());
                } else {
                    creditTotal = Math.addExact(creditTotal, entry.amountVnd());
                }
            }
        } catch (ArithmeticException ex) {
            throw new BusinessException(
                    "Tổng giá trị bút toán vượt quá giới hạn tính toán hợp lệ.",
                    HttpStatus.BAD_REQUEST,
                    "AMOUNT_OVERFLOW"
            );
        }
        if (debitTotal != creditTotal) {
            throw new IllegalStateException(
                    "Ledger journal is unbalanced: debit=" + debitTotal + ", credit=" + creditTotal
            );
        }
        return debitTotal;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WalletSummaryResponse getWalletSummary(long userId) {
        WalletRow wallet = findWalletByUserId(userId);
        if (wallet == null) {
            return new WalletSummaryResponse(
                    null,
                    userId,
                    BOOK_SIMULATED,
                    releaseMode,
                    0L,
                    0L,
                    0L,
                    0L,
                    0L,
                    0L,
                    List.of(),
                    List.of()
            );
        }

        List<WalletHoldResponse> activeHolds = jdbcTemplate.query(
                """
                SELECT id, survey_id, reference_code, amount_vnd, remaining_vnd, status, created_at, updated_at
                FROM wallet_holds
                WHERE wallet_id = ? AND status = 'ACTIVE'
                ORDER BY created_at DESC, id DESC
                """,
                (rs, rowNum) -> {
                    long surveyIdVal = rs.getLong("survey_id");
                    Long surveyId = rs.wasNull() ? null : surveyIdVal;
                    Timestamp createdAt = rs.getTimestamp("created_at");
                    Timestamp updatedAt = rs.getTimestamp("updated_at");
                    return new WalletHoldResponse(
                            rs.getLong("id"),
                            surveyId,
                            rs.getString("reference_code"),
                            rs.getLong("amount_vnd"),
                            rs.getLong("remaining_vnd"),
                            rs.getString("status"),
                            createdAt == null ? null : createdAt.toInstant(),
                            updatedAt == null ? null : updatedAt.toInstant()
                    );
                },
                wallet.id()
        );

        List<WalletTransactionResponse> recentTransactions = jdbcTemplate.query(
                """
                SELECT id, type, amount, balance_after, reference_code, description, status, created_at
                FROM transactions
                WHERE wallet_id = ?
                ORDER BY created_at DESC, id DESC
                LIMIT ?
                """,
                (rs, rowNum) -> {
                    Timestamp createdAt = rs.getTimestamp("created_at");
                    return new WalletTransactionResponse(
                            rs.getLong("id"),
                            rs.getString("type"),
                            rs.getLong("amount"),
                            rs.getLong("balance_after"),
                            rs.getString("reference_code"),
                            rs.getString("description"),
                            rs.getString("status"),
                            createdAt == null ? null : createdAt.toInstant()
                    );
                },
                wallet.id(),
                RECENT_TX_LIMIT
        );

        WalletPendingBreakdown breakdown = computeWalletPendingBreakdown(userId);
        return new WalletSummaryResponse(
                wallet.id(),
                wallet.userId(),
                wallet.bookCode(),
                releaseMode,
                wallet.availableBalance(),
                wallet.pendingBalance(),
                wallet.totalEarned(),
                breakdown.studentPendingRewardVnd(),
                breakdown.studentWithdrawingVnd(),
                breakdown.creatorSurveyEscrowVnd(),
                activeHolds,
                recentTransactions
        );
    }

    /**
     * Pure read-only ledger breakdown of wallets.pending_balance into mutually exclusive buckets:
     * student_pending (unapproved rewards, non-withdrawable), student_withdrawing, and creator escrow
     * (survey_free + attempt_reserved). Returns ZERO if the user has no wallet row yet.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WalletPendingBreakdown computeWalletPendingBreakdown(long userId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                SELECT e.account_code,
                       COALESCE(SUM(CASE WHEN e.direction = 'CREDIT' THEN e.amount_vnd ELSE -e.amount_vnd END), 0) AS net_vnd
                FROM wallets w
                JOIN ledger_entries e ON e.wallet_id = w.id
                JOIN ledger_journals j ON j.id = e.journal_id
                WHERE w.user_id = ?
                  AND w.book_code = ?
                  AND j.book_code = ?
                  AND e.account_code IN ('student_pending', 'student_withdrawing', 'survey_free', 'attempt_reserved')
                GROUP BY e.account_code
                """,
                userId,
                BOOK_SIMULATED,
                BOOK_SIMULATED
        );
        long studentPending = 0L;
        long studentWithdrawing = 0L;
        long creatorEscrow = 0L;
        for (Map<String, Object> row : rows) {
            String account = (String) row.get("account_code");
            long net = toExactLong(row.get("net_vnd"));
            if (net < 0L) {
                throw new IllegalStateException(
                        "Negative simulated ledger bucket detected for userId=" + userId + ", account=" + account + ", net=" + net
                );
            }
            if (ACCOUNT_STUDENT_PENDING.equals(account)) {
                studentPending = net;
            } else if (ACCOUNT_STUDENT_WITHDRAWING.equals(account)) {
                studentWithdrawing = net;
            } else if (ACCOUNT_SURVEY_FREE.equals(account) || ACCOUNT_ATTEMPT_RESERVED.equals(account)) {
                creatorEscrow = Math.addExact(creatorEscrow, net);
            }
        }
        return new WalletPendingBreakdown(studentPending, studentWithdrawing, creatorEscrow);
    }

    /**
     * Pure read-only global reconciliation across SIMULATED ledger journals, entries, wallets, and active holds (S4-04).
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LedgerReconciliationResponse reconcileSimulatedLedger() {
        Map<String, Object> totals = jdbcTemplate.queryForMap(
                """
                SELECT
                    (SELECT COUNT(*) FROM ledger_journals WHERE book_code = ?) AS journal_count,
                    (SELECT COUNT(*) FROM ledger_entries e JOIN ledger_journals j ON j.id = e.journal_id WHERE j.book_code = ?) AS entry_count,
                    (SELECT COALESCE(SUM(e.amount_vnd), 0) FROM ledger_entries e JOIN ledger_journals j ON j.id = e.journal_id WHERE j.book_code = ? AND e.direction = 'DEBIT') AS total_debit,
                    (SELECT COALESCE(SUM(e.amount_vnd), 0) FROM ledger_entries e JOIN ledger_journals j ON j.id = e.journal_id WHERE j.book_code = ? AND e.direction = 'CREDIT') AS total_credit,
                    (SELECT COUNT(*) FROM (
                        SELECT j.id
                        FROM ledger_journals j
                        LEFT JOIN ledger_entries e ON e.journal_id = j.id
                        WHERE j.book_code = ?
                        GROUP BY j.id
                        HAVING COUNT(e.id) = 0
                            OR COALESCE(SUM(CASE WHEN e.direction = 'DEBIT' THEN e.amount_vnd ELSE 0 END), 0)
                            <> COALESCE(SUM(CASE WHEN e.direction = 'CREDIT' THEN e.amount_vnd ELSE 0 END), 0)
                    ) u) AS unbalanced_count,
                    (SELECT COALESCE(SUM(available_balance), 0) FROM wallets WHERE book_code = ?) AS wallet_avail_col,
                    (SELECT COALESCE(SUM(pending_balance), 0) FROM wallets WHERE book_code = ?) AS wallet_pending_col,
                    (SELECT COALESCE(SUM(remaining_vnd), 0) FROM wallet_holds WHERE book_code = ? AND status = 'ACTIVE') AS active_hold_col
                """,
                BOOK_SIMULATED, BOOK_SIMULATED, BOOK_SIMULATED, BOOK_SIMULATED,
                BOOK_SIMULATED, BOOK_SIMULATED, BOOK_SIMULATED, BOOK_SIMULATED
        );

        long journalCount = toExactLong(totals.get("journal_count"));
        long entryCount = toExactLong(totals.get("entry_count"));
        long totalDebitVnd = toExactLong(totals.get("total_debit"));
        long totalCreditVnd = toExactLong(totals.get("total_credit"));
        long unbalancedJournalCount = toExactLong(totals.get("unbalanced_count"));
        long totalWalletAvailableCol = toExactLong(totals.get("wallet_avail_col"));
        long totalWalletPendingCol = toExactLong(totals.get("wallet_pending_col"));
        long totalActiveHoldCol = toExactLong(totals.get("active_hold_col"));

        List<Map<String, Object>> accountRows = jdbcTemplate.queryForList(
                """
                SELECT e.account_code,
                       COALESCE(SUM(CASE WHEN e.direction = 'CREDIT' THEN e.amount_vnd ELSE -e.amount_vnd END), 0) AS net_vnd,
                       COALESCE(SUM(CASE WHEN e.wallet_id IS NOT NULL THEN (CASE WHEN e.direction = 'CREDIT' THEN e.amount_vnd ELSE -e.amount_vnd END) ELSE 0 END), 0) AS wallet_net_vnd
                FROM ledger_entries e
                JOIN ledger_journals j ON j.id = e.journal_id
                WHERE j.book_code = ?
                GROUP BY e.account_code
                ORDER BY e.account_code ASC
                """,
                BOOK_SIMULATED
        );

        Map<String, Long> accountNetBalances = new LinkedHashMap<>();
        long ledgerWalletAvailNet = 0L;
        long ledgerWalletPendingNet = 0L;
        long ledgerSurveyFreeNet = 0L;
        for (Map<String, Object> row : accountRows) {
            String account = (String) row.get("account_code");
            long net = toExactLong(row.get("net_vnd"));
            long walletNet = toExactLong(row.get("wallet_net_vnd"));
            accountNetBalances.put(account, net);
            if (ACCOUNT_CREATOR_AVAILABLE.equals(account) || ACCOUNT_STUDENT_AVAILABLE.equals(account)) {
                ledgerWalletAvailNet = Math.addExact(ledgerWalletAvailNet, walletNet);
            }
            if (ACCOUNT_SURVEY_FREE.equals(account)
                    || ACCOUNT_ATTEMPT_RESERVED.equals(account)
                    || ACCOUNT_STUDENT_PENDING.equals(account)
                    || ACCOUNT_STUDENT_WITHDRAWING.equals(account)) {
                ledgerWalletPendingNet = Math.addExact(ledgerWalletPendingNet, walletNet);
            }
            if (ACCOUNT_SURVEY_FREE.equals(account)) {
                ledgerSurveyFreeNet = walletNet;
            }
        }

        Timestamp dbNow = jdbcTemplate.queryForObject("SELECT clock_timestamp()", Timestamp.class);
        Instant checkedAt = dbNow == null ? Instant.now() : dbNow.toInstant();

        boolean balanced = (totalDebitVnd == totalCreditVnd);
        boolean walletAvailableMatches = (totalWalletAvailableCol == ledgerWalletAvailNet);
        boolean walletPendingMatches = (totalWalletPendingCol == ledgerWalletPendingNet);
        boolean holdRemainingMatches = (totalActiveHoldCol == ledgerSurveyFreeNet);
        boolean allInvariantsMatch = balanced
                && unbalancedJournalCount == 0L
                && walletAvailableMatches
                && walletPendingMatches
                && holdRemainingMatches;

        return new LedgerReconciliationResponse(
                BOOK_SIMULATED,
                releaseMode,
                journalCount,
                entryCount,
                totalDebitVnd,
                totalCreditVnd,
                balanced,
                unbalancedJournalCount,
                accountNetBalances,
                totalWalletAvailableCol,
                ledgerWalletAvailNet,
                walletAvailableMatches,
                totalWalletPendingCol,
                ledgerWalletPendingNet,
                walletPendingMatches,
                totalActiveHoldCol,
                ledgerSurveyFreeNet,
                holdRemainingMatches,
                allInvariantsMatch,
                checkedAt
        );
    }

    @Transactional
    public LedgerJournalResponse grantTestCredit(
            User currentUser,
            AdminTestCreditRequest request,
            String clientIp
    ) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        assertSimulatedTestCreditAllowed();

        long targetUserId = request.targetUserId();
        long amountVnd = request.amountVnd();
        if (targetUserId <= 0L) {
            throw new BusinessException("Mã người dùng không hợp lệ.", HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        }
        if (amountVnd < 1L || amountVnd > MAX_TEST_CREDIT_VND) {
            throw new BusinessException(
                    "Số tiền cấp thử nghiệm phải từ 1đ đến 100.000.000đ.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_AMOUNT"
            );
        }
        String trimmedReason = requireReason(request.reason());
        String idempotencyKey = requireClientIdempotencyKey(request.idempotencyKey());
        String fingerprint = sha256Hex(EVENT_TEST_CREDIT + "|" + targetUserId + "|" + amountVnd + "|" + trimmedReason);

        acquireAdvisoryLock("hcmue_ledger_idem:" + BOOK_SIMULATED + ":" + idempotencyKey);

        LedgerJournalResponse existing = findJournalByIdempotency(BOOK_SIMULATED, idempotencyKey, fingerprint);
        if (existing != null) {
            return existing;
        }

        Integer userExists = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE id = ?",
                Integer.class,
                targetUserId
        );
        if (userExists == null || userExists == 0) {
            throw new BusinessException("Không tìm thấy tài khoản người dùng nhận số dư.", HttpStatus.NOT_FOUND, "USER_NOT_FOUND");
        }

        ensureWalletRowExists(targetUserId);
        WalletRow wallet = lockWalletByUserId(targetUserId);
        assertWalletBookMatches(wallet, BOOK_SIMULATED);
        final long newAvailable;
        try {
            newAvailable = Math.addExact(wallet.availableBalance(), amountVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số dư ví vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        jdbcTemplate.update(
                """
                UPDATE wallets
                SET available_balance = ?, version = version + 1, updated_at = clock_timestamp()
                WHERE id = ?
                """,
                newAvailable,
                wallet.id()
        );

        String referenceCode = generateReferenceCode("SIM-CR");
        List<LedgerEntrySpec> entries = List.of(
                new LedgerEntrySpec(null, ACCOUNT_MOCK_CASH_SOURCE, DIRECTION_DEBIT, amountVnd, null, null),
                new LedgerEntrySpec(wallet.id(), ACCOUNT_CREATOR_AVAILABLE, DIRECTION_CREDIT, amountVnd, newAvailable, null)
        );
        long journalId = postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_TEST_CREDIT,
                referenceCode,
                idempotencyKey,
                fingerprint,
                null,
                admin.getId(),
                trimmedReason,
                entries
        );

        insertTransactionProjection(
                wallet.id(),
                EVENT_TEST_CREDIT,
                amountVnd,
                newAvailable,
                referenceCode,
                "[MÔ PHỎNG] " + trimmedReason
        );

        Map<String, Object> auditMeta = new LinkedHashMap<>();
        auditMeta.put("journalId", journalId);
        auditMeta.put("referenceCode", referenceCode);
        auditMeta.put("idempotencyKey", idempotencyKey);
        auditMeta.put("amountVnd", amountVnd);
        auditMeta.put("balanceAfterVnd", newAvailable);
        auditMeta.put("bookCode", BOOK_SIMULATED);
        auditLogService.record(
                "TEST_BALANCE_GRANTED",
                admin.getId(),
                targetUserId,
                trimmedReason,
                clientIp,
                toJson(auditMeta)
        );

        return loadJournalById(journalId);
    }

    private static long toExactLong(Object value) {
        if (value == null) return 0L;
        if (value instanceof BigDecimal bd) return bd.longValueExact();
        if (value instanceof BigInteger bi) return bi.longValueExact();
        if (value instanceof Long l) return l;
        if (value instanceof Integer i) return i.longValue();
        return new BigDecimal(value.toString()).longValueExact();
    }

    @Transactional
    public LedgerJournalResponse holdBudget(
            long userId,
            long amountVnd,
            Long surveyId,
            String surveyTitle,
            String idempotencyKey
    ) {
        assertSimulatedBookOnly(releaseMode);
        if (amountVnd <= 0L) {
            throw new BusinessException("Số tiền tạm giữ phải lớn hơn 0.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }
        String normalizedKey = (idempotencyKey == null || idempotencyKey.isBlank()) ? null : requireIdempotencyKey(idempotencyKey);
        String fingerprint = normalizedKey == null
                ? null
                : sha256Hex(EVENT_HOLD_BUDGET + "|" + userId + "|" + amountVnd + "|" + (surveyId == null ? "" : surveyId));

        if (normalizedKey != null) {
            acquireAdvisoryLock("hcmue_ledger_idem:" + BOOK_SIMULATED + ":" + normalizedKey);
            LedgerJournalResponse existing = findJournalByIdempotency(BOOK_SIMULATED, normalizedKey, fingerprint);
            if (existing != null) {
                return existing;
            }
        }

        ensureWalletRowExists(userId);
        WalletRow wallet = lockWalletByUserId(userId);
        assertWalletBookMatches(wallet, BOOK_SIMULATED);
        if (wallet.availableBalance() < amountVnd) {
            throw new BusinessException(
                    "Số dư khả dụng không đủ để khởi tạo khảo sát này. Cần: "
                            + amountVnd + "đ, hiện có: " + wallet.availableBalance() + "đ.",
                    HttpStatus.BAD_REQUEST,
                    "INSUFFICIENT_FUNDS"
            );
        }

        final long newAvailable;
        final long newPending;
        try {
            newAvailable = Math.subtractExact(wallet.availableBalance(), amountVnd);
            newPending = Math.addExact(wallet.pendingBalance(), amountVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số dư tạm giữ vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        int updated = jdbcTemplate.update(
                """
                UPDATE wallets
                SET available_balance = available_balance - ?,
                    pending_balance = pending_balance + ?,
                    version = version + 1,
                    updated_at = clock_timestamp()
                WHERE id = ? AND available_balance >= ?
                """,
                amountVnd,
                amountVnd,
                wallet.id(),
                amountVnd
        );
        if (updated != 1) {
            throw new BusinessException("Số dư khả dụng không đủ để tạm giữ ngân sách.", HttpStatus.BAD_REQUEST, "INSUFFICIENT_FUNDS");
        }

        String referenceCode = generateReferenceCode("HOLD");
        String description = truncate("Tạm giữ ngân sách cho đề tài khảo sát: " + (surveyTitle == null ? "" : surveyTitle), MAX_REASON_LENGTH);
        List<LedgerEntrySpec> entries = List.of(
                new LedgerEntrySpec(wallet.id(), ACCOUNT_CREATOR_AVAILABLE, DIRECTION_DEBIT, amountVnd, newAvailable, surveyId),
                new LedgerEntrySpec(wallet.id(), ACCOUNT_SURVEY_FREE, DIRECTION_CREDIT, amountVnd, newPending, surveyId)
        );
        long journalId = postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_HOLD_BUDGET,
                referenceCode,
                normalizedKey,
                fingerprint,
                null,
                userId,
                description,
                entries
        );

        jdbcTemplate.update(
                """
                INSERT INTO wallet_holds (
                    book_code, wallet_id, survey_id, journal_id,
                    reference_code, idempotency_key, amount_vnd, remaining_vnd, status,
                    created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', clock_timestamp(), clock_timestamp())
                """,
                BOOK_SIMULATED,
                wallet.id(),
                surveyId,
                journalId,
                referenceCode,
                normalizedKey,
                amountVnd,
                amountVnd
        );

        insertTransactionProjection(
                wallet.id(),
                EVENT_HOLD_BUDGET,
                amountVnd,
                newAvailable,
                referenceCode,
                description
        );

        return loadJournalById(journalId);
    }

    /**
     * Atomically holds survey budget from creator's available balance into survey_free
     * during independent Admin approval (S3-04).
     * Participates strictly in the caller's transaction (no REQUIRES_NEW) so any failure
     * after this call rolls back wallet, hold, journal, and transaction projection together.
     */
    @Transactional
    public SurveyBudgetHoldResult holdBudgetForSurveyApproval(
            long creatorId,
            long actorAdminId,
            long amountVnd,
            long surveyId,
            String surveyTitle,
            String businessIdempotencyKey
    ) {
        if (amountVnd <= 0L) {
            throw new BusinessException("Số tiền tạm giữ phải lớn hơn 0.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }
        assertSimulatedBookOnly(releaseMode);

        String normalizedKey = requireSystemIdempotencyKey(businessIdempotencyKey);
        String fingerprint = sha256Hex(EVENT_HOLD_BUDGET + "|" + creatorId + "|" + amountVnd + "|" + surveyId);

        acquireAdvisoryLock("hcmue_ledger_idem:" + BOOK_SIMULATED + ":" + normalizedKey);
        LedgerJournalResponse existing = findJournalByIdempotency(BOOK_SIMULATED, normalizedKey, fingerprint);
        if (existing != null) {
            List<Map<String, Object>> holds = jdbcTemplate.queryForList(
                    """
                    SELECT h.id, h.journal_id, h.survey_id, h.reference_code, h.amount_vnd, h.remaining_vnd, h.status, w.available_balance
                    FROM wallet_holds h
                    JOIN wallets w ON w.id = h.wallet_id
                    WHERE h.journal_id = ?
                    """,
                    existing.id()
            );
            if (holds.size() != 1) {
                throw new BusinessException(
                        "Không tìm thấy khoản tạm giữ duy nhất gắn với bút toán HOLD_BUDGET.",
                        HttpStatus.CONFLICT,
                        "HOLD_NOT_REVERSIBLE"
                );
            }
            Map<String, Object> hold = holds.get(0);
            Long holdSurveyId = hold.get("survey_id") == null ? null : ((Number) hold.get("survey_id")).longValue();
            String holdStatus = (String) hold.get("status");
            long holdAmount = ((Number) hold.get("amount_vnd")).longValue();
            long holdRemaining = ((Number) hold.get("remaining_vnd")).longValue();
            if (!Long.valueOf(surveyId).equals(holdSurveyId) || !"ACTIVE".equals(holdStatus) || holdRemaining != holdAmount) {
                throw new BusinessException(
                        "Khoản tạm giữ ngân sách không còn hợp lệ hoặc không khớp khảo sát.",
                        HttpStatus.CONFLICT,
                        "HOLD_NOT_REVERSIBLE"
                );
            }
            return new SurveyBudgetHoldResult(
                    ((Number) hold.get("id")).longValue(),
                    ((Number) hold.get("journal_id")).longValue(),
                    (String) hold.get("reference_code"),
                    holdAmount,
                    ((Number) hold.get("available_balance")).longValue()
            );
        }

        ensureWalletRowExists(creatorId);
        WalletRow wallet = lockWalletByUserId(creatorId);
        assertWalletBookMatches(wallet, BOOK_SIMULATED);
        if (wallet.availableBalance() < amountVnd) {
            throw new BusinessException(
                    "Số dư khả dụng của người đăng không đủ để duyệt khảo sát. Cần: "
                            + amountVnd + "đ, hiện có: " + wallet.availableBalance() + "đ.",
                    HttpStatus.BAD_REQUEST,
                    "INSUFFICIENT_FUNDS"
            );
        }

        final long newAvailable;
        final long newPending;
        try {
            newAvailable = Math.subtractExact(wallet.availableBalance(), amountVnd);
            newPending = Math.addExact(wallet.pendingBalance(), amountVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số dư tạm giữ vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        int updated = jdbcTemplate.update(
                """
                UPDATE wallets
                SET available_balance = available_balance - ?,
                    pending_balance = pending_balance + ?,
                    version = version + 1,
                    updated_at = clock_timestamp()
                WHERE id = ? AND available_balance >= ?
                """,
                amountVnd,
                amountVnd,
                wallet.id(),
                amountVnd
        );
        if (updated != 1) {
            throw new BusinessException(
                    "Số dư khả dụng của người đăng không đủ để tạm giữ ngân sách.",
                    HttpStatus.BAD_REQUEST,
                    "INSUFFICIENT_FUNDS"
            );
        }

        String referenceCode = generateReferenceCode("HOLD");
        String description = truncate("Tạm giữ ngân sách khi duyệt khảo sát #" + surveyId + ": " + (surveyTitle == null ? "" : surveyTitle), MAX_REASON_LENGTH);
        List<LedgerEntrySpec> entries = List.of(
                new LedgerEntrySpec(wallet.id(), ACCOUNT_CREATOR_AVAILABLE, DIRECTION_DEBIT, amountVnd, newAvailable, surveyId),
                new LedgerEntrySpec(wallet.id(), ACCOUNT_SURVEY_FREE, DIRECTION_CREDIT, amountVnd, newPending, surveyId)
        );
        long journalId = postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_HOLD_BUDGET,
                referenceCode,
                normalizedKey,
                fingerprint,
                null,
                actorAdminId,
                description,
                entries
        );

        Long holdId = jdbcTemplate.queryForObject(
                """
                INSERT INTO wallet_holds (
                    book_code, wallet_id, survey_id, journal_id,
                    reference_code, idempotency_key, amount_vnd, remaining_vnd, status,
                    created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', clock_timestamp(), clock_timestamp())
                RETURNING id
                """,
                Long.class,
                BOOK_SIMULATED,
                wallet.id(),
                surveyId,
                journalId,
                referenceCode,
                normalizedKey,
                amountVnd,
                amountVnd
        );
        if (holdId == null) {
            throw new IllegalStateException("Failed to create wallet hold for survey approval");
        }

        insertTransactionProjection(
                wallet.id(),
                EVENT_HOLD_BUDGET,
                amountVnd,
                newAvailable,
                referenceCode,
                description
        );

        return new SurveyBudgetHoldResult(holdId, journalId, referenceCode, amountVnd, newAvailable);
    }

    /**
     * Atomically settles one survey submission against the creator's ACTIVE budget hold in SIMULATED mode.
     * Enforces canonical lock order inside caller transaction: surveys -> wallets (id ASC) -> wallet_holds.
     * Posts a single balanced journal: DEBIT survey_free(creatorWallet) P = CREDIT student_available R + CREDIT platform_revenue F.
     */
    @Transactional
    public LedgerJournalResponse settleSurveySubmissionFromHold(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            String surveyTitle
    ) {
        return settleSurveySubmissionFromHold(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                surveyTitle,
                false
        );
    }

    @Transactional
    public LedgerJournalResponse settleSurveySubmissionFromHold(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            String surveyTitle,
            boolean hasMoreActiveAttempts
    ) {
        assertSimulatedBookOnly(releaseMode);
        if (creatorId == studentId) {
            throw new BusinessException(
                    "Chủ sở hữu khảo sát không thể tự tham gia khảo sát của chính mình.",
                    HttpStatus.FORBIDDEN,
                    "CREATOR_CANNOT_PARTICIPATE"
            );
        }
        if (pricePerResponseVnd <= 0L || rewardPerResponseVnd < 0L || platformFeePerResponseVnd < 0L) {
            throw new BusinessException("Số tiền quyết toán khảo sát không hợp lệ.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }
        final long totalCredits;
        try {
            totalCredits = Math.addExact(rewardPerResponseVnd, platformFeePerResponseVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số tiền quyết toán vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }
        if (totalCredits != pricePerResponseVnd) {
            throw new BusinessException("Cân đối đơn giá P != R + F khi quyết toán khảo sát.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }

        ensureWalletRowExists(creatorId);
        ensureWalletRowExists(studentId);
        long creatorWalletId = loadWalletByUserId(creatorId).id();
        long studentWalletId = loadWalletByUserId(studentId).id();

        // Lock both wallets strictly in ascending ID order to avoid deadlocks
        long firstWalletId = Math.min(creatorWalletId, studentWalletId);
        long secondWalletId = Math.max(creatorWalletId, studentWalletId);
        WalletRow firstLocked = lockWalletById(firstWalletId);
        WalletRow secondLocked = (secondWalletId == firstWalletId) ? firstLocked : lockWalletById(secondWalletId);
        WalletRow creatorWallet = (creatorWalletId == firstWalletId) ? firstLocked : secondLocked;
        WalletRow studentWallet = (studentWalletId == firstWalletId) ? firstLocked : secondLocked;

        assertWalletBookMatches(creatorWallet, BOOK_SIMULATED);
        assertWalletBookMatches(studentWallet, BOOK_SIMULATED);

        long[] holdState = jdbcTemplate.query(
                """
                SELECT wallet_id, remaining_vnd, CASE WHEN status = 'ACTIVE' THEN 1 ELSE 0 END
                FROM wallet_holds
                WHERE id = ? AND book_code = ? AND survey_id = ?
                FOR UPDATE
                """,
                rs -> rs.next() ? new long[] { rs.getLong(1), rs.getLong(2), rs.getLong(3) } : null,
                holdId,
                BOOK_SIMULATED,
                surveyId
        );
        if (holdState == null || holdState[0] != creatorWallet.id() || holdState[2] != 1L) {
            throw new BusinessException(
                    "Khoản tạm giữ ngân sách của khảo sát không còn hiệu lực.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }
        if (holdState[1] < pricePerResponseVnd || creatorWallet.pendingBalance() < pricePerResponseVnd) {
            throw new BusinessException(
                    "Số dư tạm giữ của khảo sát không đủ để quyết toán phản hồi.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_SURVEY_HOLD"
            );
        }

        final long newCreatorPending;
        final long newHoldRemaining;
        final long newStudentAvailable;
        final long newStudentTotalEarned;
        try {
            newCreatorPending = Math.subtractExact(creatorWallet.pendingBalance(), pricePerResponseVnd);
            newHoldRemaining = Math.subtractExact(holdState[1], pricePerResponseVnd);
            newStudentAvailable = Math.addExact(studentWallet.availableBalance(), rewardPerResponseVnd);
            newStudentTotalEarned = Math.addExact(studentWallet.totalEarned(), rewardPerResponseVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số dư quyết toán vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        int creatorUpdated = jdbcTemplate.update(
                """
                UPDATE wallets
                SET pending_balance = pending_balance - ?,
                    version = version + 1,
                    updated_at = clock_timestamp()
                WHERE id = ? AND pending_balance >= ?
                """,
                pricePerResponseVnd,
                creatorWallet.id(),
                pricePerResponseVnd
        );
        if (creatorUpdated != 1) {
            throw new BusinessException(
                    "Số dư tạm giữ trên ví người đăng không đủ để quyết toán.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_SURVEY_HOLD"
            );
        }

        if (rewardPerResponseVnd > 0L) {
            jdbcTemplate.update(
                    """
                    UPDATE wallets
                    SET available_balance = ?,
                        total_earned = ?,
                        version = version + 1,
                        updated_at = clock_timestamp()
                    WHERE id = ?
                    """,
                    newStudentAvailable,
                    newStudentTotalEarned,
                    studentWallet.id()
            );
        }

        String nextHoldStatus = (newHoldRemaining == 0L && !hasMoreActiveAttempts) ? "SETTLED" : "ACTIVE";
        int holdUpdated = jdbcTemplate.update(
                """
                UPDATE wallet_holds
                SET remaining_vnd = ?,
                    status = ?,
                    updated_at = clock_timestamp()
                WHERE id = ? AND book_code = ? AND survey_id = ?
                """,
                newHoldRemaining,
                nextHoldStatus,
                holdId,
                BOOK_SIMULATED,
                surveyId
        );
        if (holdUpdated != 1) {
            throw new BusinessException(
                    "Khoản tạm giữ ngân sách của khảo sát không còn hiệu lực.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }

        String referenceCode = generateReferenceCode("REWARD");
        String description = truncate("Quyết toán phản hồi khảo sát #" + surveyId + ": " + (surveyTitle == null ? "" : surveyTitle), MAX_REASON_LENGTH);
        List<LedgerEntrySpec> entries = new ArrayList<>();
        entries.add(new LedgerEntrySpec(creatorWallet.id(), ACCOUNT_SURVEY_FREE, DIRECTION_DEBIT, pricePerResponseVnd, newCreatorPending, surveyId));
        if (rewardPerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(studentWallet.id(), ACCOUNT_STUDENT_AVAILABLE, DIRECTION_CREDIT, rewardPerResponseVnd, newStudentAvailable, surveyId));
        }
        if (platformFeePerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(null, ACCOUNT_PLATFORM_REVENUE, DIRECTION_CREDIT, platformFeePerResponseVnd, null, surveyId));
        }

        long journalId = postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_REWARD,
                referenceCode,
                null,
                null,
                null,
                studentId,
                description,
                entries
        );

        if (rewardPerResponseVnd > 0L) {
            insertTransactionProjection(
                    studentWallet.id(),
                    EVENT_REWARD,
                    rewardPerResponseVnd,
                    newStudentAvailable,
                    referenceCode,
                    description
            );
        }

        return loadJournalById(journalId);
    }

    /**
     * Atomically reserves P VND from a survey's active hold when a student starts an attempt (S4-01).
     * Reclassifies escrow from survey_free -> attempt_reserved while keeping wallets.pending_balance unchanged.
     * Caller MUST already hold the parent surveys row lock to preserve canonical lock ordering:
     * surveys -> participations -> attempts -> wallets (id ASC) -> wallet_holds.
     */
    @Transactional
    public long reserveAttemptBudget(
            long creatorId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long studentId,
            String attemptRef,
            String surveyTitle
    ) {
        if (pricePerResponseVnd <= 0L) {
            throw new BusinessException("Giá tạm giữ cho lượt làm phải lớn hơn 0.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }
        assertSimulatedBookOnly(releaseMode);

        ensureWalletRowExists(creatorId);
        WalletRow creatorWallet = lockWalletByUserId(creatorId);
        assertWalletBookMatches(creatorWallet, BOOK_SIMULATED);

        List<Map<String, Object>> holds = jdbcTemplate.queryForList(
                """
                SELECT id, wallet_id, survey_id, amount_vnd, remaining_vnd, status
                FROM wallet_holds
                WHERE id = ? AND book_code = ? AND survey_id = ?
                FOR UPDATE
                """,
                holdId,
                BOOK_SIMULATED,
                surveyId
        );
        if (holds.isEmpty()) {
            throw new BusinessException(
                    "Không tìm thấy khoản tạm giữ ngân sách của khảo sát.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }
        Map<String, Object> hold = holds.get(0);
        long holdWalletId = ((Number) hold.get("wallet_id")).longValue();
        String holdStatus = (String) hold.get("status");
        long holdRemaining = ((Number) hold.get("remaining_vnd")).longValue();
        if (holdWalletId != creatorWallet.id() || !"ACTIVE".equals(holdStatus)) {
            throw new BusinessException(
                    "Khoản tạm giữ ngân sách của khảo sát không còn hiệu lực.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }
        if (holdRemaining < pricePerResponseVnd) {
            throw new BusinessException(
                    "Ngân sách khả dụng của khảo sát không đủ để giữ suất mới.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_SURVEY_HOLD"
            );
        }

        // Keep wallet_holds.status = 'ACTIVE' even when remaining_vnd reaches 0 so expired/abandoned attempts can return funds cleanly.
        int updated = jdbcTemplate.update(
                """
                UPDATE wallet_holds
                SET remaining_vnd = remaining_vnd - ?,
                    updated_at = clock_timestamp()
                WHERE id = ?
                  AND book_code = ?
                  AND survey_id = ?
                  AND status = 'ACTIVE'
                  AND remaining_vnd >= ?
                """,
                pricePerResponseVnd,
                holdId,
                BOOK_SIMULATED,
                surveyId,
                pricePerResponseVnd
        );
        if (updated != 1) {
            throw new BusinessException(
                    "Ngân sách khả dụng của khảo sát không đủ để giữ suất mới.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_SURVEY_HOLD"
            );
        }

        String referenceCode = generateReferenceCode("RSV");
        String description = truncate(
                "Tạm giữ suất lượt làm " + attemptRef + " (khảo sát #" + surveyId + ": " + (surveyTitle == null ? "" : surveyTitle) + ")",
                MAX_REASON_LENGTH
        );
        List<LedgerEntrySpec> entries = List.of(
                new LedgerEntrySpec(creatorWallet.id(), ACCOUNT_SURVEY_FREE, DIRECTION_DEBIT, pricePerResponseVnd, creatorWallet.pendingBalance(), surveyId),
                new LedgerEntrySpec(creatorWallet.id(), ACCOUNT_ATTEMPT_RESERVED, DIRECTION_CREDIT, pricePerResponseVnd, creatorWallet.pendingBalance(), surveyId)
        );
        return postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_ATTEMPT_RESERVE,
                referenceCode,
                null,
                null,
                null,
                studentId,
                description,
                entries
        );
    }

    /**
     * Atomically releases P VND from attempt_reserved back to survey_free when an attempt expires or is abandoned (S4-01).
     * Caller MUST already hold the parent surveys and attempts row locks to preserve canonical lock ordering.
     */
    @Transactional
    public long releaseAttemptBudget(
            long creatorId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long actorUserId,
            String attemptRef,
            String reason
    ) {
        if (pricePerResponseVnd <= 0L) {
            throw new BusinessException("Số tiền hoàn giữ suất phải lớn hơn 0.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }
        assertSimulatedBookOnly(releaseMode);

        ensureWalletRowExists(creatorId);
        WalletRow creatorWallet = lockWalletByUserId(creatorId);
        assertWalletBookMatches(creatorWallet, BOOK_SIMULATED);

        List<Map<String, Object>> holds = jdbcTemplate.queryForList(
                """
                SELECT id, wallet_id, survey_id, amount_vnd, remaining_vnd, status
                FROM wallet_holds
                WHERE id = ? AND book_code = ? AND survey_id = ?
                FOR UPDATE
                """,
                holdId,
                BOOK_SIMULATED,
                surveyId
        );
        if (holds.isEmpty()) {
            throw new BusinessException(
                    "Không tìm thấy khoản tạm giữ ngân sách của khảo sát.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }
        Map<String, Object> hold = holds.get(0);
        long holdWalletId = ((Number) hold.get("wallet_id")).longValue();
        String holdStatus = (String) hold.get("status");
        long holdAmount = ((Number) hold.get("amount_vnd")).longValue();
        long holdRemaining = ((Number) hold.get("remaining_vnd")).longValue();
        final long nextRemaining;
        try {
            nextRemaining = Math.addExact(holdRemaining, pricePerResponseVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Giá trị hoàn giữ suất vượt quá giới hạn tính toán hợp lệ.", HttpStatus.CONFLICT, "AMOUNT_OVERFLOW");
        }
        if (holdWalletId != creatorWallet.id()
                || (!"ACTIVE".equals(holdStatus) && !"SETTLED".equals(holdStatus))
                || nextRemaining > holdAmount) {
            throw new BusinessException(
                    "Khoản tạm giữ ngân sách không hợp lệ để hoàn giữ suất.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }

        int updated = jdbcTemplate.update(
                """
                UPDATE wallet_holds
                SET remaining_vnd = remaining_vnd + ?,
                    status = CASE WHEN status = 'SETTLED' THEN 'ACTIVE' ELSE status END,
                    updated_at = clock_timestamp()
                WHERE id = ?
                  AND book_code = ?
                  AND survey_id = ?
                  AND status IN ('ACTIVE', 'SETTLED')
                  AND (amount_vnd - remaining_vnd) >= ?
                """,
                pricePerResponseVnd,
                holdId,
                BOOK_SIMULATED,
                surveyId,
                pricePerResponseVnd
        );
        if (updated != 1) {
            throw new BusinessException(
                    "Khoản tạm giữ ngân sách không hợp lệ để hoàn giữ suất.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }

        String referenceCode = generateReferenceCode("REL");
        String description = truncate(
                "Hoàn suất lượt làm " + attemptRef + " (" + (reason == null ? "released" : reason) + ")",
                MAX_REASON_LENGTH
        );
        List<LedgerEntrySpec> entries = List.of(
                new LedgerEntrySpec(creatorWallet.id(), ACCOUNT_ATTEMPT_RESERVED, DIRECTION_DEBIT, pricePerResponseVnd, creatorWallet.pendingBalance(), surveyId),
                new LedgerEntrySpec(creatorWallet.id(), ACCOUNT_SURVEY_FREE, DIRECTION_CREDIT, pricePerResponseVnd, creatorWallet.pendingBalance(), surveyId)
        );
        return postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_ATTEMPT_RELEASE,
                referenceCode,
                null,
                null,
                null,
                actorUserId,
                description,
                entries
        );
    }

    /**
     * Atomically settles a submission backed by an active ATT_STARTED reservation (S4-01 B-01).
     * Debits attempt_reserved (never survey_free / remaining_vnd, which was already decremented at start),
     * decreases creator pending_balance by P, credits student available_balance by R and platform_revenue by F.
     * Transitions wallet_holds.status to SETTLED only when remaining_vnd == 0 and no other active attempts remain.
     */
    @Transactional
    public LedgerJournalResponse settleSurveyAttemptFromReserved(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            String attemptRef,
            String surveyTitle,
            boolean hasMoreActiveAttempts
    ) {
        assertSimulatedBookOnly(releaseMode);
        if (creatorId == studentId) {
            throw new BusinessException(
                    "Chủ sở hữu khảo sát không thể tự tham gia khảo sát của chính mình.",
                    HttpStatus.FORBIDDEN,
                    "CREATOR_CANNOT_PARTICIPATE"
            );
        }
        if (pricePerResponseVnd <= 0L || rewardPerResponseVnd < 0L || platformFeePerResponseVnd < 0L) {
            throw new BusinessException("Số tiền quyết toán khảo sát không hợp lệ.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }
        final long totalCredits;
        try {
            totalCredits = Math.addExact(rewardPerResponseVnd, platformFeePerResponseVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số tiền quyết toán vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }
        if (totalCredits != pricePerResponseVnd) {
            throw new BusinessException("Cân đối đơn giá P != R + F khi quyết toán khảo sát.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }

        ensureWalletRowExists(creatorId);
        ensureWalletRowExists(studentId);
        long creatorWalletId = loadWalletByUserId(creatorId).id();
        long studentWalletId = loadWalletByUserId(studentId).id();

        long firstWalletId = Math.min(creatorWalletId, studentWalletId);
        long secondWalletId = Math.max(creatorWalletId, studentWalletId);
        WalletRow firstLocked = lockWalletById(firstWalletId);
        WalletRow secondLocked = (secondWalletId == firstWalletId) ? firstLocked : lockWalletById(secondWalletId);
        WalletRow creatorWallet = (creatorWalletId == firstWalletId) ? firstLocked : secondLocked;
        WalletRow studentWallet = (studentWalletId == firstWalletId) ? firstLocked : secondLocked;

        assertWalletBookMatches(creatorWallet, BOOK_SIMULATED);
        assertWalletBookMatches(studentWallet, BOOK_SIMULATED);

        long[] holdState = jdbcTemplate.query(
                """
                SELECT wallet_id, remaining_vnd, CASE WHEN status = 'ACTIVE' THEN 1 ELSE 0 END
                FROM wallet_holds
                WHERE id = ? AND book_code = ? AND survey_id = ?
                FOR UPDATE
                """,
                rs -> rs.next() ? new long[] { rs.getLong(1), rs.getLong(2), rs.getLong(3) } : null,
                holdId,
                BOOK_SIMULATED,
                surveyId
        );
        if (holdState == null || holdState[0] != creatorWallet.id() || holdState[2] != 1L) {
            throw new BusinessException(
                    "Khoản tạm giữ ngân sách của khảo sát không còn hiệu lực.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }
        if (creatorWallet.pendingBalance() < pricePerResponseVnd) {
            throw new BusinessException(
                    "Số dư tạm giữ trên ví người đăng không đủ để quyết toán.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_SURVEY_HOLD"
            );
        }

        final long newCreatorPending;
        final long newStudentAvailable;
        final long newStudentTotalEarned;
        try {
            newCreatorPending = Math.subtractExact(creatorWallet.pendingBalance(), pricePerResponseVnd);
            newStudentAvailable = Math.addExact(studentWallet.availableBalance(), rewardPerResponseVnd);
            newStudentTotalEarned = Math.addExact(studentWallet.totalEarned(), rewardPerResponseVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số dư quyết toán vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        int creatorUpdated = jdbcTemplate.update(
                """
                UPDATE wallets
                SET pending_balance = pending_balance - ?,
                    version = version + 1,
                    updated_at = clock_timestamp()
                WHERE id = ? AND pending_balance >= ?
                """,
                pricePerResponseVnd,
                creatorWallet.id(),
                pricePerResponseVnd
        );
        if (creatorUpdated != 1) {
            throw new BusinessException(
                    "Số dư tạm giữ trên ví người đăng không đủ để quyết toán.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_SURVEY_HOLD"
            );
        }

        if (rewardPerResponseVnd > 0L) {
            jdbcTemplate.update(
                    """
                    UPDATE wallets
                    SET available_balance = ?,
                        total_earned = ?,
                        version = version + 1,
                        updated_at = clock_timestamp()
                    WHERE id = ?
                    """,
                    newStudentAvailable,
                    newStudentTotalEarned,
                    studentWallet.id()
            );
        }

        String nextHoldStatus = (holdState[1] == 0L && !hasMoreActiveAttempts) ? "SETTLED" : "ACTIVE";
        jdbcTemplate.update(
                """
                UPDATE wallet_holds
                SET status = ?,
                    updated_at = clock_timestamp()
                WHERE id = ? AND book_code = ? AND survey_id = ?
                """,
                nextHoldStatus,
                holdId,
                BOOK_SIMULATED,
                surveyId
        );

        String referenceCode = generateReferenceCode("REWARD");
        String description = truncate(
                "Quyết toán lượt làm " + attemptRef + " (khảo sát #" + surveyId + ": " + (surveyTitle == null ? "" : surveyTitle) + ")",
                MAX_REASON_LENGTH
        );
        List<LedgerEntrySpec> entries = new ArrayList<>();
        entries.add(new LedgerEntrySpec(creatorWallet.id(), ACCOUNT_ATTEMPT_RESERVED, DIRECTION_DEBIT, pricePerResponseVnd, newCreatorPending, surveyId));
        if (rewardPerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(studentWallet.id(), ACCOUNT_STUDENT_AVAILABLE, DIRECTION_CREDIT, rewardPerResponseVnd, newStudentAvailable, surveyId));
        }
        if (platformFeePerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(null, ACCOUNT_PLATFORM_REVENUE, DIRECTION_CREDIT, platformFeePerResponseVnd, null, surveyId));
        }

        long journalId = postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_REWARD,
                referenceCode,
                null,
                null,
                null,
                studentId,
                description,
                entries
        );

        if (rewardPerResponseVnd > 0L) {
            insertTransactionProjection(
                    studentWallet.id(),
                    EVENT_REWARD,
                    rewardPerResponseVnd,
                    newStudentAvailable,
                    referenceCode,
                    description
            );
        }

        return loadJournalById(journalId);
    }

    /**
     * Atomically posts the S4-02 JP submission entry moving P VND from attempt_reserved into
     * student_pending (R) and deferred_fee (F). Keeps student available_balance/total_earned untouched
     * until approval (S4-03/S4-04/S4-05) and keeps wallet_holds.remaining_vnd unchanged.
     * Caller MUST already hold parent surveys -> attempts row locks to preserve canonical lock order.
     */
    @Transactional
    public long moveAttemptReserveToStudentPending(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            String attemptRef,
            String surveyTitle,
            boolean hasMoreInFlightObligations
    ) {
        assertSimulatedBookOnly(releaseMode);
        if (creatorId == studentId) {
            throw new BusinessException(
                    "Chủ sở hữu khảo sát không thể tự tham gia khảo sát của chính mình.",
                    HttpStatus.FORBIDDEN,
                    "CREATOR_CANNOT_PARTICIPATE"
            );
        }
        if (pricePerResponseVnd <= 0L || rewardPerResponseVnd < 0L || platformFeePerResponseVnd < 0L) {
            throw new BusinessException("Số tiền ghi nhận phản hồi không hợp lệ.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }
        final long totalCredits;
        try {
            totalCredits = Math.addExact(rewardPerResponseVnd, platformFeePerResponseVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số tiền ghi nhận vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }
        if (totalCredits != pricePerResponseVnd) {
            throw new BusinessException("Cân đối đơn giá P != R + F khi ghi nhận phản hồi.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }

        ensureWalletRowExists(creatorId);
        ensureWalletRowExists(studentId);
        long creatorWalletId = loadWalletByUserId(creatorId).id();
        long studentWalletId = loadWalletByUserId(studentId).id();

        long firstWalletId = Math.min(creatorWalletId, studentWalletId);
        long secondWalletId = Math.max(creatorWalletId, studentWalletId);
        WalletRow firstLocked = lockWalletById(firstWalletId);
        WalletRow secondLocked = (secondWalletId == firstWalletId) ? firstLocked : lockWalletById(secondWalletId);
        WalletRow creatorWallet = (creatorWalletId == firstWalletId) ? firstLocked : secondLocked;
        WalletRow studentWallet = (studentWalletId == firstWalletId) ? firstLocked : secondLocked;

        assertWalletBookMatches(creatorWallet, BOOK_SIMULATED);
        assertWalletBookMatches(studentWallet, BOOK_SIMULATED);

        long[] holdState = jdbcTemplate.query(
                """
                SELECT wallet_id, remaining_vnd, CASE WHEN status = 'ACTIVE' THEN 1 ELSE 0 END
                FROM wallet_holds
                WHERE id = ? AND book_code = ? AND survey_id = ?
                FOR UPDATE
                """,
                rs -> rs.next() ? new long[] { rs.getLong(1), rs.getLong(2), rs.getLong(3) } : null,
                holdId,
                BOOK_SIMULATED,
                surveyId
        );
        if (holdState == null || holdState[0] != creatorWallet.id() || holdState[2] != 1L) {
            throw new BusinessException(
                    "Khoản tạm giữ ngân sách của khảo sát không còn hiệu lực.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }
        if (creatorWallet.pendingBalance() < pricePerResponseVnd) {
            throw new BusinessException(
                    "Số dư tạm giữ trên ví người đăng không đủ để chuyển sang chờ duyệt.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_SURVEY_HOLD"
            );
        }

        final long newCreatorPending;
        final long newStudentPending;
        try {
            newCreatorPending = Math.subtractExact(creatorWallet.pendingBalance(), pricePerResponseVnd);
            newStudentPending = Math.addExact(studentWallet.pendingBalance(), rewardPerResponseVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số dư chờ duyệt vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        int creatorUpdated = jdbcTemplate.update(
                """
                UPDATE wallets
                SET pending_balance = pending_balance - ?,
                    version = version + 1,
                    updated_at = clock_timestamp()
                WHERE id = ? AND pending_balance >= ?
                """,
                pricePerResponseVnd,
                creatorWallet.id(),
                pricePerResponseVnd
        );
        if (creatorUpdated != 1) {
            throw new BusinessException(
                    "Số dư tạm giữ trên ví người đăng không đủ để chuyển sang chờ duyệt.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_SURVEY_HOLD"
            );
        }

        if (rewardPerResponseVnd > 0L) {
            jdbcTemplate.update(
                    """
                    UPDATE wallets
                    SET pending_balance = ?,
                        version = version + 1,
                        updated_at = clock_timestamp()
                    WHERE id = ?
                    """,
                    newStudentPending,
                    studentWallet.id()
            );
        }

        String nextHoldStatus = (holdState[1] == 0L && !hasMoreInFlightObligations) ? "SETTLED" : "ACTIVE";
        jdbcTemplate.update(
                """
                UPDATE wallet_holds
                SET status = ?,
                    updated_at = clock_timestamp()
                WHERE id = ? AND book_code = ? AND survey_id = ?
                """,
                nextHoldStatus,
                holdId,
                BOOK_SIMULATED,
                surveyId
        );

        String referenceCode = generateReferenceCode("SUB");
        String description = truncate(
                "Chờ duyệt phản hồi lượt làm " + attemptRef + " (khảo sát #" + surveyId + ": " + (surveyTitle == null ? "" : surveyTitle) + ")",
                MAX_REASON_LENGTH
        );
        List<LedgerEntrySpec> entries = new ArrayList<>();
        entries.add(new LedgerEntrySpec(creatorWallet.id(), ACCOUNT_ATTEMPT_RESERVED, DIRECTION_DEBIT, pricePerResponseVnd, newCreatorPending, surveyId));
        if (rewardPerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(studentWallet.id(), ACCOUNT_STUDENT_PENDING, DIRECTION_CREDIT, rewardPerResponseVnd, newStudentPending, surveyId));
        }
        if (platformFeePerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(null, ACCOUNT_DEFERRED_FEE, DIRECTION_CREDIT, platformFeePerResponseVnd, null, surveyId));
        }

        return postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_ATTEMPT_SUBMIT,
                referenceCode,
                null,
                null,
                null,
                studentId,
                description,
                entries
        );
    }

    /**
     * Atomically posts the S4-03 JA approval entry releasing student_pending (R) and deferred_fee (F)
     * into student_available (R) and platform_revenue (F).
     * Caller MUST already hold parent surveys -> submissions row locks to preserve canonical lock order.
     */
    @Transactional
    public long approvePendingSubmission(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            long actorUserId,
            String attemptRef,
            String surveyTitle,
            boolean hasMoreInFlightObligations
    ) {
        return approvePendingSubmission(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                actorUserId,
                attemptRef,
                surveyTitle,
                hasMoreInFlightObligations,
                null
        );
    }

    @Transactional
    public long approvePendingSubmission(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            long actorUserId,
            String attemptRef,
            String surveyTitle,
            boolean hasMoreInFlightObligations,
            Long submissionId
    ) {
        assertSimulatedBookOnly(releaseMode);
        if (creatorId == studentId) {
            throw new BusinessException(
                    "Chủ sở hữu khảo sát không thể tự duyệt thưởng cho chính mình.",
                    HttpStatus.FORBIDDEN,
                    "CREATOR_CANNOT_PARTICIPATE"
            );
        }
        validateAttemptAmounts(pricePerResponseVnd, rewardPerResponseVnd, platformFeePerResponseVnd);

        ensureWalletRowExists(creatorId);
        ensureWalletRowExists(studentId);
        long creatorWalletId = loadWalletByUserId(creatorId).id();
        long studentWalletId = loadWalletByUserId(studentId).id();

        long firstWalletId = Math.min(creatorWalletId, studentWalletId);
        long secondWalletId = Math.max(creatorWalletId, studentWalletId);
        WalletRow firstLocked = lockWalletById(firstWalletId);
        WalletRow secondLocked = (secondWalletId == firstWalletId) ? firstLocked : lockWalletById(secondWalletId);
        WalletRow creatorWallet = (creatorWalletId == firstWalletId) ? firstLocked : secondLocked;
        WalletRow studentWallet = (studentWalletId == firstWalletId) ? firstLocked : secondLocked;

        assertWalletBookMatches(creatorWallet, BOOK_SIMULATED);
        assertWalletBookMatches(studentWallet, BOOK_SIMULATED);

        long[] holdState = lockActiveHoldState(holdId, creatorWallet.id(), surveyId);
        if (studentWallet.pendingBalance() < rewardPerResponseVnd) {
            throw new BusinessException(
                    "Số dư chờ duyệt trên ví sinh viên không khớp để quyết toán.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_PENDING_BALANCE"
            );
        }

        final long newStudentPending;
        final long newStudentAvailable;
        final long newTotalEarned;
        try {
            newStudentPending = Math.subtractExact(studentWallet.pendingBalance(), rewardPerResponseVnd);
            newStudentAvailable = Math.addExact(studentWallet.availableBalance(), rewardPerResponseVnd);
            newTotalEarned = Math.addExact(studentWallet.totalEarned(), rewardPerResponseVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số dư thưởng vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        if (rewardPerResponseVnd > 0L) {
            int updated = jdbcTemplate.update(
                    """
                    UPDATE wallets
                    SET pending_balance = pending_balance - ?,
                        available_balance = ?,
                        total_earned = ?,
                        version = version + 1,
                        updated_at = clock_timestamp()
                    WHERE id = ? AND pending_balance >= ?
                    """,
                    rewardPerResponseVnd,
                    newStudentAvailable,
                    newTotalEarned,
                    studentWallet.id(),
                    rewardPerResponseVnd
            );
            if (updated != 1) {
                throw new BusinessException(
                        "Số dư chờ duyệt trên ví sinh viên không khớp để quyết toán.",
                        HttpStatus.CONFLICT,
                        "INSUFFICIENT_PENDING_BALANCE"
                );
            }
        }

        String nextHoldStatus = (holdState[1] == 0L && !hasMoreInFlightObligations) ? "SETTLED" : "ACTIVE";
        jdbcTemplate.update(
                """
                UPDATE wallet_holds
                SET status = ?,
                    updated_at = clock_timestamp()
                WHERE id = ? AND book_code = ? AND survey_id = ?
                """,
                nextHoldStatus,
                holdId,
                BOOK_SIMULATED,
                surveyId
        );

        String referenceCode = generateReferenceCode("APR");
        String description = truncate(
                "Duyệt phản hồi lượt làm " + attemptRef + " (khảo sát #" + surveyId + ": " + (surveyTitle == null ? "" : surveyTitle) + ")",
                MAX_REASON_LENGTH
        );
        List<LedgerEntrySpec> entries = new ArrayList<>();
        if (rewardPerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(studentWallet.id(), ACCOUNT_STUDENT_PENDING, DIRECTION_DEBIT, rewardPerResponseVnd, newStudentPending, surveyId));
        }
        if (platformFeePerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(null, ACCOUNT_DEFERRED_FEE, DIRECTION_DEBIT, platformFeePerResponseVnd, null, surveyId));
        }
        if (rewardPerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(studentWallet.id(), ACCOUNT_STUDENT_AVAILABLE, DIRECTION_CREDIT, rewardPerResponseVnd, newStudentAvailable, surveyId));
        }
        if (platformFeePerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(null, ACCOUNT_PLATFORM_REVENUE, DIRECTION_CREDIT, platformFeePerResponseVnd, null, surveyId));
        }

        long journalId = postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_SUBMISSION_APPROVE,
                referenceCode,
                null,
                null,
                null,
                actorUserId,
                description,
                entries,
                submissionId
        );

        if (rewardPerResponseVnd > 0L) {
            insertTransactionProjection(
                    studentWallet.id(),
                    EVENT_REWARD,
                    rewardPerResponseVnd,
                    newStudentAvailable,
                    referenceCode,
                    description
            );
        }
        return journalId;
    }

    /**
     * Atomically posts the S4-03 JR rejection entry moving student_pending (R) and deferred_fee (F)
     * into rejection_reserve (P) for the 3-business-day appeal window. Keeps wallet_holds.status = ACTIVE
     * and does NOT credit student available_balance, total_earned, platform_revenue, or creator_available.
     * Caller MUST already hold parent surveys -> submissions row locks.
     */
    @Transactional
    public long rejectPendingSubmission(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            long actorUserId,
            String attemptRef,
            String surveyTitle
    ) {
        return rejectPendingSubmission(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                actorUserId,
                attemptRef,
                surveyTitle,
                null
        );
    }

    @Transactional
    public long rejectPendingSubmission(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            long actorUserId,
            String attemptRef,
            String surveyTitle,
            Long submissionId
    ) {
        assertSimulatedBookOnly(releaseMode);
        if (creatorId == studentId) {
            throw new BusinessException(
                    "Chủ sở hữu khảo sát không thể tự xử lý phản hồi của chính mình.",
                    HttpStatus.FORBIDDEN,
                    "CREATOR_CANNOT_PARTICIPATE"
            );
        }
        validateAttemptAmounts(pricePerResponseVnd, rewardPerResponseVnd, platformFeePerResponseVnd);

        ensureWalletRowExists(creatorId);
        ensureWalletRowExists(studentId);
        long creatorWalletId = loadWalletByUserId(creatorId).id();
        long studentWalletId = loadWalletByUserId(studentId).id();

        long firstWalletId = Math.min(creatorWalletId, studentWalletId);
        long secondWalletId = Math.max(creatorWalletId, studentWalletId);
        WalletRow firstLocked = lockWalletById(firstWalletId);
        WalletRow secondLocked = (secondWalletId == firstWalletId) ? firstLocked : lockWalletById(secondWalletId);
        WalletRow creatorWallet = (creatorWalletId == firstWalletId) ? firstLocked : secondLocked;
        WalletRow studentWallet = (studentWalletId == firstWalletId) ? firstLocked : secondLocked;

        assertWalletBookMatches(creatorWallet, BOOK_SIMULATED);
        assertWalletBookMatches(studentWallet, BOOK_SIMULATED);

        lockActiveHoldState(holdId, creatorWallet.id(), surveyId);
        if (studentWallet.pendingBalance() < rewardPerResponseVnd) {
            throw new BusinessException(
                    "Số dư chờ duyệt trên ví sinh viên không khớp để chuyển sang quỹ chờ khiếu nại.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_PENDING_BALANCE"
            );
        }

        final long newStudentPending;
        try {
            newStudentPending = Math.subtractExact(studentWallet.pendingBalance(), rewardPerResponseVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số dư chờ duyệt vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        if (rewardPerResponseVnd > 0L) {
            int updated = jdbcTemplate.update(
                    """
                    UPDATE wallets
                    SET pending_balance = pending_balance - ?,
                        version = version + 1,
                        updated_at = clock_timestamp()
                    WHERE id = ? AND pending_balance >= ?
                    """,
                    rewardPerResponseVnd,
                    studentWallet.id(),
                    rewardPerResponseVnd
            );
            if (updated != 1) {
                throw new BusinessException(
                        "Số dư chờ duyệt trên ví sinh viên không khớp để chuyển sang quỹ chờ khiếu nại.",
                        HttpStatus.CONFLICT,
                        "INSUFFICIENT_PENDING_BALANCE"
                );
            }
        }

        String referenceCode = generateReferenceCode("REJ");
        String description = truncate(
                "Từ chối phản hồi lượt làm " + attemptRef + " (giữ dự phòng khiếu nại, khảo sát #" + surveyId + ": " + (surveyTitle == null ? "" : surveyTitle) + ")",
                MAX_REASON_LENGTH
        );
        List<LedgerEntrySpec> entries = new ArrayList<>();
        if (rewardPerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(studentWallet.id(), ACCOUNT_STUDENT_PENDING, DIRECTION_DEBIT, rewardPerResponseVnd, newStudentPending, surveyId));
        }
        if (platformFeePerResponseVnd > 0L) {
            entries.add(new LedgerEntrySpec(null, ACCOUNT_DEFERRED_FEE, DIRECTION_DEBIT, platformFeePerResponseVnd, null, surveyId));
        }
        entries.add(new LedgerEntrySpec(null, ACCOUNT_REJECTION_RESERVE, DIRECTION_CREDIT, pricePerResponseVnd, null, surveyId));

        return postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_SUBMISSION_REJECT,
                referenceCode,
                null,
                null,
                null,
                actorUserId,
                description,
                entries,
                submissionId
        );
    }

    private void validateAttemptAmounts(
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd
    ) {
        if (pricePerResponseVnd <= 0L || rewardPerResponseVnd < 0L || platformFeePerResponseVnd < 0L) {
            throw new BusinessException("Số tiền ghi nhận phản hồi không hợp lệ.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }
        final long totalCredits;
        try {
            totalCredits = Math.addExact(rewardPerResponseVnd, platformFeePerResponseVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số tiền ghi nhận vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }
        if (totalCredits != pricePerResponseVnd) {
            throw new BusinessException("Cân đối đơn giá P != R + F khi xử lý phản hồi.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }
    }

    private long[] lockActiveHoldState(long holdId, long creatorWalletId, long surveyId) {
        long[] holdState = jdbcTemplate.query(
                """
                SELECT wallet_id, remaining_vnd, CASE WHEN status = 'ACTIVE' THEN 1 ELSE 0 END
                FROM wallet_holds
                WHERE id = ? AND book_code = ? AND survey_id = ?
                FOR UPDATE
                """,
                rs -> rs.next() ? new long[] { rs.getLong(1), rs.getLong(2), rs.getLong(3) } : null,
                holdId,
                BOOK_SIMULATED,
                surveyId
        );
        if (holdState == null || holdState[0] != creatorWalletId || holdState[2] != 1L) {
            throw new BusinessException(
                    "Khoản tạm giữ ngân sách của khảo sát không còn hiệu lực.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }
        return holdState;
    }

    @Transactional
    public LedgerJournalResponse rewardStudent(long studentId, long rewardAmountVnd, Long surveyId, String surveyTitle) {
        assertSimulatedBookOnly(releaseMode);
        if (rewardAmountVnd <= 0L) {
            throw new BusinessException("Số tiền thưởng phải lớn hơn 0.", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }

        ensureWalletRowExists(studentId);
        WalletRow wallet = lockWalletByUserId(studentId);
        assertWalletBookMatches(wallet, BOOK_SIMULATED);
        final long newAvailable;
        final long newTotalEarned;
        try {
            newAvailable = Math.addExact(wallet.availableBalance(), rewardAmountVnd);
            newTotalEarned = Math.addExact(wallet.totalEarned(), rewardAmountVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số dư thưởng vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        jdbcTemplate.update(
                """
                UPDATE wallets
                SET available_balance = ?,
                    total_earned = ?,
                    version = version + 1,
                    updated_at = clock_timestamp()
                WHERE id = ?
                """,
                newAvailable,
                newTotalEarned,
                wallet.id()
        );

        String referenceCode = generateReferenceCode("REWARD");
        String description = truncate("Thưởng hoàn thành khảo sát: " + (surveyTitle == null ? "" : surveyTitle), MAX_REASON_LENGTH);
        List<LedgerEntrySpec> entries = List.of(
                new LedgerEntrySpec(null, ACCOUNT_SURVEY_FREE, DIRECTION_DEBIT, rewardAmountVnd, null, surveyId),
                new LedgerEntrySpec(wallet.id(), ACCOUNT_STUDENT_AVAILABLE, DIRECTION_CREDIT, rewardAmountVnd, newAvailable, surveyId)
        );
        long journalId = postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_REWARD,
                referenceCode,
                null,
                null,
                null,
                studentId,
                description,
                entries
        );

        insertTransactionProjection(
                wallet.id(),
                EVENT_REWARD,
                rewardAmountVnd,
                newAvailable,
                referenceCode,
                description
        );

        return loadJournalById(journalId);
    }

    @Transactional
    public LedgerJournalResponse requestWithdrawal(long userId, long amountVnd, String bankInfo, String idempotencyKey) {
        assertSimulatedBookOnly(releaseMode);
        if (amountVnd < MIN_WITHDRAWAL_VND) {
            throw new BusinessException(
                    "Hạn mức rút tiền tối thiểu là 30.000 VNĐ theo quy định PRD",
                    HttpStatus.BAD_REQUEST,
                    "MIN_WITHDRAWAL_30K"
            );
        }
        String trimmedBankInfo = bankInfo == null ? "" : bankInfo.trim();
        if (trimmedBankInfo.length() < 4 || trimmedBankInfo.length() > 200) {
            throw new BusinessException(
                    "Thông tin tài khoản nhận phải từ 4 đến 200 ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        String normalizedKey = requireClientIdempotencyKey(idempotencyKey);
        String fingerprint = sha256Hex(EVENT_WITHDRAWAL_REQUEST + "|" + userId + "|" + amountVnd + "|" + sha256Hex(trimmedBankInfo));

        acquireAdvisoryLock("hcmue_ledger_idem:" + BOOK_SIMULATED + ":" + normalizedKey);
        LedgerJournalResponse existing = findJournalByIdempotency(BOOK_SIMULATED, normalizedKey, fingerprint);
        if (existing != null) {
            return existing;
        }

        ensureWalletRowExists(userId);
        WalletRow wallet = lockWalletByUserId(userId);
        assertWalletBookMatches(wallet, BOOK_SIMULATED);
        if (wallet.availableBalance() < amountVnd) {
            throw new BusinessException(
                    "Số dư khả dụng không đủ để rút tiền. Khoản thưởng đang chờ duyệt chưa được phép rút.",
                    HttpStatus.BAD_REQUEST,
                    "INSUFFICIENT_BALANCE"
            );
        }

        final long newAvailable;
        final long newPending;
        try {
            newAvailable = Math.subtractExact(wallet.availableBalance(), amountVnd);
            newPending = Math.addExact(wallet.pendingBalance(), amountVnd);
        } catch (ArithmeticException ex) {
            throw new BusinessException("Số dư rút tiền vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        int updated = jdbcTemplate.update(
                """
                UPDATE wallets
                SET available_balance = available_balance - ?,
                    pending_balance = pending_balance + ?,
                    version = version + 1,
                    updated_at = clock_timestamp()
                WHERE id = ? AND available_balance >= ?
                """,
                amountVnd,
                amountVnd,
                wallet.id(),
                amountVnd
        );
        if (updated != 1) {
            throw new BusinessException("Số dư khả dụng không đủ để rút tiền.", HttpStatus.BAD_REQUEST, "INSUFFICIENT_BALANCE");
        }

        String referenceCode = generateReferenceCode("WD");
        String description = truncate("Yêu cầu rút thưởng mô phỏng (" + maskBankInfo(trimmedBankInfo) + ")", MAX_REASON_LENGTH);
        List<LedgerEntrySpec> entries = List.of(
                new LedgerEntrySpec(wallet.id(), ACCOUNT_STUDENT_AVAILABLE, DIRECTION_DEBIT, amountVnd, newAvailable, null),
                new LedgerEntrySpec(wallet.id(), ACCOUNT_STUDENT_WITHDRAWING, DIRECTION_CREDIT, amountVnd, newPending, null)
        );
        long journalId = postJournalAndEntries(
                BOOK_SIMULATED,
                EVENT_WITHDRAWAL_REQUEST,
                referenceCode,
                normalizedKey,
                fingerprint,
                null,
                userId,
                description,
                entries
        );

        insertTransactionProjection(
                wallet.id(),
                "WITHDRAWAL",
                amountVnd,
                newAvailable,
                referenceCode,
                description
        );

        return loadJournalById(journalId);
    }

    @Transactional
    public LedgerJournalResponse reverseJournal(
            User currentUser,
            long journalId,
            ReverseJournalRequest request,
            String clientIp
    ) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        String trimmedReason = requireReason(request.reason());
        String idempotencyKey = requireClientIdempotencyKey(request.idempotencyKey());
        String fingerprint = sha256Hex(EVENT_COMPENSATING_REVERSAL + "|" + journalId);

        List<Map<String, Object>> targetRows = jdbcTemplate.queryForList(
                "SELECT book_code, event_type FROM ledger_journals WHERE id = ?",
                journalId
        );
        if (targetRows.isEmpty()) {
            throw new BusinessException("Không tìm thấy bút toán sổ cái cần đảo.", HttpStatus.NOT_FOUND, "JOURNAL_NOT_FOUND");
        }
        String targetBook = (String) targetRows.get(0).get("book_code");
        String targetEventType = (String) targetRows.get(0).get("event_type");
        assertSimulatedBookOnly(targetBook);

        // Canonical lock order (S304-F1/F4): surveys (if HOLD_BUDGET linked) -> IDEM -> REV -> wallets (id ASC) -> wallet_holds
        if (EVENT_HOLD_BUDGET.equals(targetEventType)) {
            List<Long> linkedSurveyIds = jdbcTemplate.queryForList(
                    "SELECT survey_id FROM wallet_holds WHERE journal_id = ? AND survey_id IS NOT NULL",
                    Long.class,
                    journalId
            );
            for (Long surveyId : new TreeSet<>(linkedSurveyIds)) {
                List<String> surveyStatuses = jdbcTemplate.queryForList(
                        "SELECT status FROM surveys WHERE id = ? FOR UPDATE",
                        String.class,
                        surveyId
                );
                if (!surveyStatuses.isEmpty()) {
                    String surveyStatus = surveyStatuses.get(0);
                    if (!"CANCELLED".equals(surveyStatus) && !"CLOSED".equals(surveyStatus)) {
                        throw new BusinessException(
                                "Không thể đảo bút toán tạm giữ HOLD_BUDGET khi khảo sát #" + surveyId
                                        + " đang ở trạng thái " + surveyStatus + ". Hãy đóng/hủy khảo sát theo quy trình riêng.",
                                HttpStatus.CONFLICT,
                                "SURVEY_ACTIVE_HOLD_NOT_REVERSIBLE"
                        );
                    }
                }
            }
        }

        // Canonical lock order: surveys -> IDEM -> REV -> wallets (id ASC) -> wallet_holds
        acquireAdvisoryLock("hcmue_ledger_idem:" + targetBook + ":" + idempotencyKey);
        LedgerJournalResponse replay = findJournalByIdempotency(targetBook, idempotencyKey, fingerprint);
        if (replay != null) {
            return replay;
        }

        acquireAdvisoryLock("hcmue_ledger_rev:" + journalId);

        LedgerJournalResponse original = findJournalById(journalId);
        if (original == null) {
            throw new BusinessException("Không tìm thấy bút toán sổ cái cần đảo.", HttpStatus.NOT_FOUND, "JOURNAL_NOT_FOUND");
        }
        if (original.reversesJournalId() != null) {
            throw new BusinessException(
                    "Không thể đảo một bút toán bù.",
                    HttpStatus.CONFLICT,
                    "CANNOT_REVERSE_REVERSAL"
            );
        }
        if (original.reversedByJournalId() != null) {
            throw new BusinessException(
                    "Bút toán này đã được đảo bằng bút toán bù #" + original.reversedByJournalId() + ".",
                    HttpStatus.CONFLICT,
                    "JOURNAL_ALREADY_REVERSED"
            );
        }
        if (EVENT_REWARD.equals(original.eventType())) {
            boolean holdBackedReward = original.entries().stream()
                    .anyMatch(e -> (ACCOUNT_SURVEY_FREE.equals(e.accountCode()) || ACCOUNT_ATTEMPT_RESERVED.equals(e.accountCode()))
                            && e.walletId() != null);
            if (holdBackedReward) {
                throw new BusinessException(
                        "Không thể đảo trực tiếp bút toán thưởng gắn tạm giữ khảo sát; hãy xử lý hoàn/tranh chấp theo quy trình khảo sát (Sprint 4).",
                        HttpStatus.CONFLICT,
                        "HOLD_REWARD_NOT_REVERSIBLE"
                );
            }
        }

        Map<Long, WalletDelta> deltas = new HashMap<>();
        for (LedgerEntryResponse entry : original.entries()) {
            if (entry.walletId() == null) {
                continue;
            }
            WalletDelta delta = deltas.computeIfAbsent(entry.walletId(), k -> new WalletDelta());
            switch (original.eventType()) {
                case EVENT_TEST_CREDIT -> {
                    if (ACCOUNT_CREATOR_AVAILABLE.equals(entry.accountCode()) && DIRECTION_CREDIT.equals(entry.direction())) {
                        delta.availableDelta = Math.subtractExact(delta.availableDelta, entry.amountVnd());
                    }
                }
                case EVENT_HOLD_BUDGET -> {
                    if (ACCOUNT_CREATOR_AVAILABLE.equals(entry.accountCode()) && DIRECTION_DEBIT.equals(entry.direction())) {
                        delta.availableDelta = Math.addExact(delta.availableDelta, entry.amountVnd());
                    } else if (ACCOUNT_SURVEY_FREE.equals(entry.accountCode()) && DIRECTION_CREDIT.equals(entry.direction())) {
                        delta.pendingDelta = Math.subtractExact(delta.pendingDelta, entry.amountVnd());
                    }
                }
                case EVENT_REWARD -> {
                    if (ACCOUNT_STUDENT_AVAILABLE.equals(entry.accountCode()) && DIRECTION_CREDIT.equals(entry.direction())) {
                        delta.availableDelta = Math.subtractExact(delta.availableDelta, entry.amountVnd());
                        delta.totalEarnedDelta = Math.subtractExact(delta.totalEarnedDelta, entry.amountVnd());
                    }
                }
                case EVENT_WITHDRAWAL_REQUEST -> {
                    if (ACCOUNT_STUDENT_AVAILABLE.equals(entry.accountCode()) && DIRECTION_DEBIT.equals(entry.direction())) {
                        delta.availableDelta = Math.addExact(delta.availableDelta, entry.amountVnd());
                    } else if (ACCOUNT_STUDENT_WITHDRAWING.equals(entry.accountCode()) && DIRECTION_CREDIT.equals(entry.direction())) {
                        delta.pendingDelta = Math.subtractExact(delta.pendingDelta, entry.amountVnd());
                    }
                }
                default -> throw new BusinessException(
                        "Loại bút toán " + original.eventType() + " chưa hỗ trợ đảo tự động.",
                        HttpStatus.CONFLICT,
                        "EVENT_NOT_REVERSIBLE"
                );
            }
        }

        // Lock all affected wallets in ascending ID order FIRST to preserve canonical lock order
        List<Long> sortedWalletIds = new ArrayList<>(new TreeSet<>(deltas.keySet()));
        Map<Long, WalletRow> lockedWallets = new HashMap<>();
        for (Long walletId : sortedWalletIds) {
            WalletRow locked = lockWalletById(walletId);
            assertWalletBookMatches(locked, original.bookCode());
            lockedWallets.put(walletId, locked);
        }

        // Lock wallet_holds strictly AFTER wallets (canonical lock order: IDEM -> REV -> wallets -> wallet_holds)
        Long holdIdToRelease = null;
        long holdAmountToRelease = 0L;
        if (EVENT_HOLD_BUDGET.equals(original.eventType())) {
            List<Map<String, Object>> holds = jdbcTemplate.queryForList(
                    "SELECT id, amount_vnd, remaining_vnd, status FROM wallet_holds WHERE journal_id = ? FOR UPDATE",
                    journalId
            );
            if (holds.size() != 1) {
                throw new BusinessException(
                        "Không tìm thấy khoản tạm giữ duy nhất gắn với bút toán HOLD_BUDGET.",
                        HttpStatus.CONFLICT,
                        "HOLD_NOT_REVERSIBLE"
                );
            }
            Map<String, Object> hold = holds.get(0);
            String status = (String) hold.get("status");
            long amount = ((Number) hold.get("amount_vnd")).longValue();
            long remaining = ((Number) hold.get("remaining_vnd")).longValue();
            if (!"ACTIVE".equals(status) || remaining != amount) {
                throw new BusinessException(
                        "Khoản tạm giữ ngân sách không còn nguyên vẹn để đảo toàn phần.",
                        HttpStatus.CONFLICT,
                        "HOLD_NOT_REVERSIBLE"
                );
            }
            holdIdToRelease = ((Number) hold.get("id")).longValue();
            holdAmountToRelease = amount;
        }

        Map<Long, WalletRow> updatedWallets = new HashMap<>();
        try {
            for (Long walletId : sortedWalletIds) {
                WalletRow wallet = lockedWallets.get(walletId);
                WalletDelta delta = deltas.get(walletId);
                long newAvail = Math.addExact(wallet.availableBalance(), delta.availableDelta);
                long newPending = Math.addExact(wallet.pendingBalance(), delta.pendingDelta);
                long newEarned = Math.addExact(wallet.totalEarned(), delta.totalEarnedDelta);
                if (newAvail < 0L || newPending < 0L || newEarned < 0L) {
                    throw new BusinessException(
                            "Không thể đảo bút toán vì số dư ví sẽ bị âm.",
                            HttpStatus.CONFLICT,
                            "INSUFFICIENT_FUNDS_FOR_REVERSAL"
                    );
                }
                updatedWallets.put(walletId, new WalletRow(
                        wallet.id(), wallet.userId(), wallet.bookCode(),
                        newAvail, newPending, newEarned, wallet.version() + 1L
                ));
            }
        } catch (ArithmeticException ex) {
            throw new BusinessException("Giá trị bút toán bù vượt quá giới hạn tính toán hợp lệ.", HttpStatus.BAD_REQUEST, "AMOUNT_OVERFLOW");
        }

        for (Long walletId : sortedWalletIds) {
            WalletRow next = updatedWallets.get(walletId);
            jdbcTemplate.update(
                    """
                    UPDATE wallets
                    SET available_balance = ?, pending_balance = ?, total_earned = ?,
                        version = version + 1, updated_at = clock_timestamp()
                    WHERE id = ?
                    """,
                    next.availableBalance(),
                    next.pendingBalance(),
                    next.totalEarned(),
                    walletId
            );
        }

        List<LedgerEntrySpec> mirroredEntries = new ArrayList<>(original.entries().size());
        for (LedgerEntryResponse origEntry : original.entries()) {
            String reversedDirection = DIRECTION_DEBIT.equals(origEntry.direction()) ? DIRECTION_CREDIT : DIRECTION_DEBIT;
            Long balanceAfter = null;
            if (origEntry.walletId() != null) {
                WalletRow after = updatedWallets.get(origEntry.walletId());
                balanceAfter = switch (origEntry.accountCode()) {
                    case ACCOUNT_CREATOR_AVAILABLE, ACCOUNT_STUDENT_AVAILABLE -> after.availableBalance();
                    case ACCOUNT_SURVEY_FREE, ACCOUNT_STUDENT_WITHDRAWING -> after.pendingBalance();
                    default -> null;
                };
            }
            mirroredEntries.add(new LedgerEntrySpec(
                    origEntry.walletId(),
                    origEntry.accountCode(),
                    reversedDirection,
                    origEntry.amountVnd(),
                    balanceAfter,
                    origEntry.surveyId()
            ));
        }

        String referenceCode = generateReferenceCode("REV");
        String description = truncate("Bút toán bù cho " + original.referenceCode() + ": " + trimmedReason, MAX_REASON_LENGTH);
        long reversalJournalId = postJournalAndEntries(
                original.bookCode(),
                EVENT_COMPENSATING_REVERSAL,
                referenceCode,
                idempotencyKey,
                fingerprint,
                journalId,
                admin.getId(),
                description,
                mirroredEntries
        );

        if (holdIdToRelease != null) {
            int holdUpdated = jdbcTemplate.update(
                    """
                    UPDATE wallet_holds
                    SET status = 'RELEASED',
                        remaining_vnd = 0,
                        release_journal_id = ?,
                        updated_at = clock_timestamp()
                    WHERE id = ? AND status = 'ACTIVE' AND remaining_vnd = ?
                    """,
                    reversalJournalId,
                    holdIdToRelease,
                    holdAmountToRelease
            );
            if (holdUpdated != 1) {
                throw new BusinessException(
                        "Không thể cập nhật trạng thái giải phóng khoản tạm giữ.",
                        HttpStatus.CONFLICT,
                        "HOLD_NOT_REVERSIBLE"
                );
            }
        }

        Long primaryTargetUserId = null;
        for (Long walletId : sortedWalletIds) {
            WalletRow after = updatedWallets.get(walletId);
            WalletDelta delta = deltas.get(walletId);
            if (primaryTargetUserId == null) {
                primaryTargetUserId = after.userId();
            }
            long netMovement = Math.max(Math.abs(delta.availableDelta), Math.abs(delta.pendingDelta));
            long walletAmount = netMovement > 0L ? netMovement : original.totalAmountVnd();
            String txRef = sortedWalletIds.size() == 1 ? referenceCode : referenceCode + "-W" + walletId;
            insertTransactionProjection(
                    walletId,
                    EVENT_COMPENSATING_REVERSAL,
                    walletAmount,
                    after.availableBalance(),
                    txRef,
                    description
            );
        }

        Map<String, Object> auditMeta = new LinkedHashMap<>();
        auditMeta.put("originalJournalId", journalId);
        auditMeta.put("originalReferenceCode", original.referenceCode());
        auditMeta.put("reversalJournalId", reversalJournalId);
        auditMeta.put("reversalReferenceCode", referenceCode);
        auditMeta.put("idempotencyKey", idempotencyKey);
        auditMeta.put("amountVnd", original.totalAmountVnd());
        auditMeta.put("bookCode", original.bookCode());
        auditLogService.record(
                "LEDGER_JOURNAL_REVERSED",
                admin.getId(),
                primaryTargetUserId,
                trimmedReason,
                clientIp,
                toJson(auditMeta)
        );

        return loadJournalById(reversalJournalId);
    }

    @Transactional(readOnly = true)
    public PagedResponse<LedgerJournalResponse> listJournals(
            int page,
            int size,
            Long userId,
            String eventType,
            String referenceCode
    ) {
        int safePage = Math.max(0, Math.min(page, 100_000));
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        long offset = (long) safePage * safeSize;

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (userId != null) {
            where.append("""
                     AND EXISTS (
                         SELECT 1 FROM ledger_entries le
                         JOIN wallets w ON w.id = le.wallet_id
                         WHERE le.journal_id = j.id AND w.user_id = ?
                     )
                    """);
            params.add(userId);
        }
        if (eventType != null && !eventType.isBlank()) {
            where.append(" AND j.event_type = ?");
            params.add(eventType.trim().toUpperCase(Locale.ROOT));
        }
        if (referenceCode != null && !referenceCode.isBlank()) {
            where.append(" AND j.reference_code = ?");
            params.add(referenceCode.trim());
        }

        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ledger_journals j" + where,
                Long.class,
                params.toArray()
        );
        long totalElements = total == null ? 0L : total;

        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(safeSize);
        dataParams.add(offset);

        List<JournalHeader> headers = jdbcTemplate.query(
                """
                SELECT j.id, j.book_code, j.currency_code, j.event_type, j.reference_code,
                       j.idempotency_key, j.reverses_journal_id, rev.id AS reversed_by_journal_id,
                       j.actor_user_id, actor.email AS actor_email, j.description, j.created_at
                FROM ledger_journals j
                LEFT JOIN ledger_journals rev ON rev.reverses_journal_id = j.id
                LEFT JOIN users actor ON actor.id = j.actor_user_id
                """ + where + " ORDER BY j.created_at DESC, j.id DESC LIMIT ? OFFSET ?",
                this::mapJournalHeader,
                dataParams.toArray()
        );

        Map<Long, List<LedgerEntryResponse>> entriesByJournal = loadEntriesByJournalIds(
                headers.stream().map(JournalHeader::id).toList()
        );

        List<LedgerJournalResponse> items = headers.stream()
                .map(h -> toJournalResponse(h, entriesByJournal.getOrDefault(h.id(), List.of())))
                .toList();

        int totalPages = totalElements == 0L ? 0 : (int) ((totalElements + safeSize - 1L) / safeSize);
        return new PagedResponse<>(items, safePage, safeSize, totalElements, totalPages);
    }

    private long postJournalAndEntries(
            String bookCode,
            String eventType,
            String referenceCode,
            String idempotencyKey,
            String requestFingerprint,
            Long reversesJournalId,
            Long actorUserId,
            String description,
            List<LedgerEntrySpec> entries
    ) {
        return postJournalAndEntries(
                bookCode,
                eventType,
                referenceCode,
                idempotencyKey,
                requestFingerprint,
                reversesJournalId,
                actorUserId,
                description,
                entries,
                null
        );
    }

    private long postJournalAndEntries(
            String bookCode,
            String eventType,
            String referenceCode,
            String idempotencyKey,
            String requestFingerprint,
            Long reversesJournalId,
            Long actorUserId,
            String description,
            List<LedgerEntrySpec> entries,
            Long submissionId
    ) {
        assertBalanced(entries);

        Long journalId = jdbcTemplate.queryForObject(
                """
                INSERT INTO ledger_journals (
                    book_code, currency_code, event_type, reference_code,
                    idempotency_key, request_fingerprint, reverses_journal_id,
                    actor_user_id, submission_id, description, created_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, clock_timestamp())
                RETURNING id
                """,
                Long.class,
                bookCode,
                CURRENCY_VND,
                eventType,
                referenceCode,
                idempotencyKey,
                requestFingerprint,
                reversesJournalId,
                actorUserId,
                submissionId,
                truncate(description, MAX_REASON_LENGTH)
        );
        if (journalId == null) {
            throw new IllegalStateException("Failed to insert ledger_journals row");
        }

        for (LedgerEntrySpec entry : entries) {
            jdbcTemplate.update(
                    """
                    INSERT INTO ledger_entries (
                        journal_id, wallet_id, account_code, direction,
                        amount_vnd, balance_after_vnd, survey_id, created_at
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, clock_timestamp())
                    """,
                    journalId,
                    entry.walletId(),
                    entry.accountCode(),
                    entry.direction(),
                    entry.amountVnd(),
                    entry.balanceAfterVnd(),
                    entry.surveyId()
            );
        }

        return journalId;
    }

    private void insertTransactionProjection(
            long walletId,
            String type,
            long amountVnd,
            long balanceAfterVnd,
            String referenceCode,
            String description
    ) {
        jdbcTemplate.update(
                """
                INSERT INTO transactions (
                    wallet_id, type, amount, balance_after, reference_code, description, status, created_at
                )
                VALUES (?, ?, ?, ?, ?, ?, 'COMPLETED', clock_timestamp())
                """,
                walletId,
                type,
                amountVnd,
                balanceAfterVnd,
                referenceCode,
                truncate(description, MAX_REASON_LENGTH)
        );
    }

    private LedgerJournalResponse findJournalByIdempotency(
            String bookCode,
            String idempotencyKey,
            String expectedFingerprint
    ) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, request_fingerprint FROM ledger_journals WHERE book_code = ? AND idempotency_key = ?",
                bookCode,
                idempotencyKey
        );
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        String storedFingerprint = (String) row.get("request_fingerprint");
        if (expectedFingerprint != null && !expectedFingerprint.equals(storedFingerprint)) {
            throw new BusinessException(
                    "Khóa chống lặp (idempotencyKey) đã được sử dụng với nội dung giao dịch khác.",
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_CONFLICT"
            );
        }
        long id = ((Number) row.get("id")).longValue();
        return loadJournalById(id);
    }

    private LedgerJournalResponse findJournalById(long journalId) {
        List<JournalHeader> headers = jdbcTemplate.query(
                """
                SELECT j.id, j.book_code, j.currency_code, j.event_type, j.reference_code,
                       j.idempotency_key, j.reverses_journal_id, rev.id AS reversed_by_journal_id,
                       j.actor_user_id, actor.email AS actor_email, j.description, j.created_at
                FROM ledger_journals j
                LEFT JOIN ledger_journals rev ON rev.reverses_journal_id = j.id
                LEFT JOIN users actor ON actor.id = j.actor_user_id
                WHERE j.id = ?
                """,
                this::mapJournalHeader,
                journalId
        );
        if (headers.isEmpty()) {
            return null;
        }
        Map<Long, List<LedgerEntryResponse>> entries = loadEntriesByJournalIds(List.of(journalId));
        return toJournalResponse(headers.get(0), entries.getOrDefault(journalId, List.of()));
    }

    private LedgerJournalResponse loadJournalById(long journalId) {
        LedgerJournalResponse journal = findJournalById(journalId);
        if (journal == null) {
            throw new IllegalStateException("Expected ledger journal #" + journalId + " to exist");
        }
        return journal;
    }

    private Map<Long, List<LedgerEntryResponse>> loadEntriesByJournalIds(List<Long> journalIds) {
        if (journalIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", Collections.nCopies(journalIds.size(), "?"));
        Map<Long, List<LedgerEntryResponse>> grouped = new HashMap<>();
        jdbcTemplate.query(
                """
                SELECT id, journal_id, wallet_id, account_code, direction,
                       amount_vnd, balance_after_vnd, survey_id, created_at
                FROM ledger_entries
                WHERE journal_id IN (""" + placeholders + ") ORDER BY id ASC",
                rs -> {
                    long journalId = rs.getLong("journal_id");
                    long walletIdVal = rs.getLong("wallet_id");
                    Long walletId = rs.wasNull() ? null : walletIdVal;
                    long balVal = rs.getLong("balance_after_vnd");
                    Long balanceAfter = rs.wasNull() ? null : balVal;
                    long surveyIdVal = rs.getLong("survey_id");
                    Long surveyId = rs.wasNull() ? null : surveyIdVal;
                    Timestamp createdAt = rs.getTimestamp("created_at");
                    grouped.computeIfAbsent(journalId, k -> new ArrayList<>()).add(new LedgerEntryResponse(
                            rs.getLong("id"),
                            walletId,
                            rs.getString("account_code"),
                            rs.getString("direction"),
                            rs.getLong("amount_vnd"),
                            balanceAfter,
                            surveyId,
                            createdAt == null ? null : createdAt.toInstant()
                    ));
                },
                journalIds.toArray()
        );
        return grouped;
    }

    private void ensureWalletRowExists(long userId) {
        jdbcTemplate.update(
                """
                INSERT INTO wallets (
                    user_id, book_code, available_balance, pending_balance, total_earned,
                    version, created_at, updated_at
                )
                VALUES (?, ?, 0, 0, 0, 0, clock_timestamp(), clock_timestamp())
                ON CONFLICT (user_id) DO NOTHING
                """,
                userId,
                BOOK_SIMULATED
        );
    }

    private WalletRow findWalletByUserId(long userId) {
        List<WalletRow> rows = jdbcTemplate.query(
                """
                SELECT id, user_id, book_code, available_balance, pending_balance, total_earned, version
                FROM wallets
                WHERE user_id = ? AND book_code = ?
                """,
                this::mapWalletRow,
                userId,
                BOOK_SIMULATED
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    private WalletRow loadWalletByUserId(long userId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT id, user_id, book_code, available_balance, pending_balance, total_earned, version
                FROM wallets
                WHERE user_id = ?
                """,
                this::mapWalletRow,
                userId
        );
    }

    private WalletRow lockWalletByUserId(long userId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT id, user_id, book_code, available_balance, pending_balance, total_earned, version
                FROM wallets
                WHERE user_id = ?
                FOR UPDATE
                """,
                this::mapWalletRow,
                userId
        );
    }

    private WalletRow lockWalletById(long walletId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT id, user_id, book_code, available_balance, pending_balance, total_earned, version
                FROM wallets
                WHERE id = ?
                FOR UPDATE
                """,
                this::mapWalletRow,
                walletId
        );
    }

    private void acquireAdvisoryLock(String lockKey) {
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                rs -> {
                    rs.next();
                    return null;
                },
                lockKey
        );
    }

    private WalletRow mapWalletRow(ResultSet rs, int rowNum) throws SQLException {
        return new WalletRow(
                rs.getLong("id"),
                rs.getLong("user_id"),
                rs.getString("book_code"),
                rs.getLong("available_balance"),
                rs.getLong("pending_balance"),
                rs.getLong("total_earned"),
                rs.getLong("version")
        );
    }

    private JournalHeader mapJournalHeader(ResultSet rs, int rowNum) throws SQLException {
        long revVal = rs.getLong("reverses_journal_id");
        Long reversesId = rs.wasNull() ? null : revVal;
        long revByVal = rs.getLong("reversed_by_journal_id");
        Long reversedById = rs.wasNull() ? null : revByVal;
        long actorVal = rs.getLong("actor_user_id");
        Long actorId = rs.wasNull() ? null : actorVal;
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new JournalHeader(
                rs.getLong("id"),
                rs.getString("book_code"),
                rs.getString("currency_code"),
                rs.getString("event_type"),
                rs.getString("reference_code"),
                rs.getString("idempotency_key"),
                reversesId,
                reversedById,
                actorId,
                rs.getString("actor_email"),
                rs.getString("description"),
                createdAt == null ? null : createdAt.toInstant()
        );
    }

    private static LedgerJournalResponse toJournalResponse(JournalHeader header, List<LedgerEntryResponse> entries) {
        long totalDebit = 0L;
        for (LedgerEntryResponse entry : entries) {
            if (DIRECTION_DEBIT.equals(entry.direction())) {
                totalDebit = Math.addExact(totalDebit, entry.amountVnd());
            }
        }
        return new LedgerJournalResponse(
                header.id(),
                header.bookCode(),
                header.currencyCode(),
                header.eventType(),
                header.referenceCode(),
                header.idempotencyKey(),
                header.reversesJournalId(),
                header.reversedByJournalId(),
                header.actorUserId(),
                header.actorEmail(),
                header.description(),
                totalDebit,
                header.createdAt(),
                entries
        );
    }

    private String generateReferenceCode(String prefix) {
        byte[] bytes = new byte[8];
        secureRandom.nextBytes(bytes);
        return prefix + "-" + HexFormat.of().withUpperCase().formatHex(bytes);
    }

    private String toJson(Map<String, Object> data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize ledger audit metadata", ex);
        }
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < MIN_REASON_LENGTH || trimmed.length() > MAX_REASON_LENGTH) {
            throw new BusinessException(
                    "Lý do phải từ 3 đến 500 ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        return trimmed;
    }

    private static String requireClientIdempotencyKey(String key) {
        String trimmed = requireIdempotencyKey(key);
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith(SYSTEM_IDEMPOTENCY_PREFIX) || lower.startsWith(LEGACY_SYSTEM_HOLD_PREFIX)) {
            throw new BusinessException(
                    "Khóa chống lặp không được bắt đầu bằng tiền tố dành riêng của hệ thống.",
                    HttpStatus.BAD_REQUEST,
                    "RESERVED_IDEMPOTENCY_KEY"
            );
        }
        return trimmed;
    }

    private static String requireSystemIdempotencyKey(String key) {
        String trimmed = requireIdempotencyKey(key);
        if (!trimmed.startsWith(SYSTEM_IDEMPOTENCY_PREFIX)) {
            throw new IllegalArgumentException("System idempotency key must start with " + SYSTEM_IDEMPOTENCY_PREFIX);
        }
        return trimmed;
    }

    private static String requireIdempotencyKey(String key) {
        String trimmed = key == null ? "" : key.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new BusinessException(
                    "Khóa chống lặp (idempotencyKey) phải từ 1 đến 128 ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        return trimmed;
    }

    private static String maskBankInfo(String raw) {
        if (raw == null || raw.isBlank()) {
            return "***";
        }
        String trimmed = raw.trim();
        if (trimmed.length() <= 4) {
            return "****";
        }
        return "***" + trimmed.substring(trimmed.length() - 4);
    }

    private static String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private record WalletRow(
            long id,
            long userId,
            String bookCode,
            long availableBalance,
            long pendingBalance,
            long totalEarned,
            long version
    ) {}

    private record JournalHeader(
            long id,
            String bookCode,
            String currencyCode,
            String eventType,
            String referenceCode,
            String idempotencyKey,
            Long reversesJournalId,
            Long reversedByJournalId,
            Long actorUserId,
            String actorEmail,
            String description,
            Instant createdAt
    ) {}

    private static final class WalletDelta {
        long availableDelta = 0L;
        long pendingDelta = 0L;
        long totalEarnedDelta = 0L;
    }
}
