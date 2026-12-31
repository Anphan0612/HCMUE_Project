package vn.edu.hcmue.nckh.wallet.dto;

import java.time.Instant;
import java.util.List;

public record LedgerJournalResponse(
        Long id,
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
        long totalAmountVnd,
        Instant createdAt,
        List<LedgerEntryResponse> entries
) {}
