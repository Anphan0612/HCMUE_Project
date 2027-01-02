package vn.edu.hcmue.nckh.wallet.dto;

import java.time.Instant;
import java.util.Map;

/**
 * Read-only double-entry ledger reconciliation snapshot across wallets and active holds (S4-04).
 */
public record LedgerReconciliationResponse(
        String bookCode,
        String releaseMode,
        long journalCount,
        long entryCount,
        long totalDebitVnd,
        long totalCreditVnd,
        boolean balanced,
        long unbalancedJournalCount,
        Map<String, Long> accountNetBalancesVnd,
        long totalWalletAvailableColumnVnd,
        long ledgerWalletAvailableNetVnd,
        boolean walletAvailableMatches,
        long totalWalletPendingColumnVnd,
        long ledgerWalletPendingNetVnd,
        boolean walletPendingMatches,
        long totalActiveHoldRemainingColumnVnd,
        long ledgerSurveyFreeNetVnd,
        boolean holdRemainingMatches,
        boolean allInvariantsMatch,
        Instant checkedAt
) {}
