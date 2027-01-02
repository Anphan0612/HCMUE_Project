package vn.edu.hcmue.nckh.wallet.dto;

/**
 * Ledger-derived breakdown of wallets.pending_balance for SIMULATED book (S4-04).
 */
public record WalletPendingBreakdown(
        long studentPendingRewardVnd,
        long studentWithdrawingVnd,
        long creatorSurveyEscrowVnd
) {
    public static final WalletPendingBreakdown ZERO = new WalletPendingBreakdown(0L, 0L, 0L);
}
