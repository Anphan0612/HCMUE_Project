package vn.edu.hcmue.nckh.wallet.dto;

import java.time.Instant;

public record WalletTransactionResponse(
        Long id,
        String type,
        long amount,
        long balanceAfter,
        String referenceCode,
        String description,
        String status,
        Instant createdAt
) {}
