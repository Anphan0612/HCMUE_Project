package vn.edu.hcmue.nckh.wallet;

/**
 * Result returned by LedgerService.holdBudgetForSurveyApproval inside the caller's transaction.
 */
public record SurveyBudgetHoldResult(
        long holdId,
        long journalId,
        String referenceCode,
        long amountVnd,
        long creatorBalanceAfterVnd
) {}
