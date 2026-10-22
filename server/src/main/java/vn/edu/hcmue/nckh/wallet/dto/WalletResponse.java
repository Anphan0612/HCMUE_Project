package vn.edu.hcmue.nckh.wallet.dto;

import vn.edu.hcmue.nckh.wallet.Transaction;

import java.util.List;

public record WalletResponse(
        Long walletId,
        Long userId,
        Long availableBalance,
        Long pendingBalance,
        Long totalEarned,
        List<Transaction> recentTransactions
) {}
