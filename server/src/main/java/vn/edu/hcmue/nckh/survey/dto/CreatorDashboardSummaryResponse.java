package vn.edu.hcmue.nckh.survey.dto;

/**
 * Aggregated owner-scoped KPIs for the Creator Dashboard (SIMULATED release mode).
 */
public record CreatorDashboardSummaryResponse(
        long totalSurveys,
        long draftCount,
        long pendingApprovalCount,
        long activeCount,
        long pausedCount,
        long completedCount,
        long closedCount,
        long rejectedCount,
        long cancelledCount,
        long publishedTargetResponses,
        long publishedCurrentResponses,
        long walletAvailableBalanceVnd,
        long walletPendingBalanceVnd,
        long totalActiveHoldAmountVnd,
        long totalActiveHoldRemainingVnd,
        String releaseMode
) {}
