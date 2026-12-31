package vn.edu.hcmue.nckh.wallet.dto;

import java.time.Instant;

public record LedgerEntryResponse(
        Long id,
        Long walletId,
        String accountCode,
        String direction,
        long amountVnd,
        Long balanceAfterVnd,
        Long surveyId,
        Instant createdAt
) {}
