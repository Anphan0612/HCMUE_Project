package vn.edu.hcmue.nckh.wallet.dto;

import java.time.Instant;

public record WalletHoldResponse(
        Long id,
        Long surveyId,
        String referenceCode,
        long amountVnd,
        long remainingVnd,
        String status,
        Instant createdAt,
        Instant updatedAt
) {}
