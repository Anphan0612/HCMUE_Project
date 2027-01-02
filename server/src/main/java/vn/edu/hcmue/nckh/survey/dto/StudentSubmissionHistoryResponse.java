package vn.edu.hcmue.nckh.survey.dto;

import vn.edu.hcmue.nckh.admin.dto.PagedResponse;

/**
 * Authenticated student's submission history paired with SIMULATED wallet balance breakdown (S4-03).
 */
public record StudentSubmissionHistoryResponse(
        long walletAvailableVnd,
        long walletPendingVnd,
        long walletTotalEarnedVnd,
        String releaseMode,
        PagedResponse<StudentSubmissionHistoryItem> page
) {}
