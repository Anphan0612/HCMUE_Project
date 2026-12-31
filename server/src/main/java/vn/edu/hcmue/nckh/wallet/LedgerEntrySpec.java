package vn.edu.hcmue.nckh.wallet;

/**
 * Immutable double-entry journal line specification before persistence.
 * All amounts are strictly positive integer VND (long).
 */
public record LedgerEntrySpec(
        Long walletId,
        String accountCode,
        String direction,
        long amountVnd,
        Long balanceAfterVnd,
        Long surveyId
) {}
