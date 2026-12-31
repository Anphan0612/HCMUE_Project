package vn.edu.hcmue.nckh.wallet.dto;

import java.util.List;

/**
 * User-facing wallet summary DTO.
 * Explicitly avoids returning raw JPA entities or privileged admin identity/audit fields.
 */
public record WalletSummaryResponse(
        Long walletId,
        Long userId,
        String bookCode,
        String releaseMode,
        long availableBalance,
        long pendingBalance,
        long totalEarned,
        List<WalletHoldResponse> activeHolds,
        List<WalletTransactionResponse> recentTransactions
) {}
