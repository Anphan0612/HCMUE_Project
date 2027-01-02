package vn.edu.hcmue.nckh.survey.dto;

import vn.edu.hcmue.nckh.admin.dto.PagedResponse;

/**
 * Authenticated student's submission history paired with SIMULATED wallet balance breakdown (S4-03/S4-04).
 */
public record StudentSubmissionHistoryResponse(
        long walletAvailableVnd,
        long walletPendingVnd,
        long walletTotalEarnedVnd,
        long studentPendingRewardVnd,
        long studentWithdrawingVnd,
        long creatorSurveyEscrowVnd,
        String releaseMode,
        PagedResponse<StudentSubmissionHistoryItem> page
) {
    public StudentSubmissionHistoryResponse(
            long walletAvailableVnd,
            long walletPendingVnd,
            long walletTotalEarnedVnd,
            String releaseMode,
            PagedResponse<StudentSubmissionHistoryItem> page
    ) {
        this(walletAvailableVnd, walletPendingVnd, walletTotalEarnedVnd, 0L, 0L, 0L, releaseMode, page);
    }
}
