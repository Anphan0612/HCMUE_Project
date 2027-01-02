package vn.edu.hcmue.nckh.survey.dto;

import vn.edu.hcmue.nckh.admin.dto.PagedResponse;

/**
 * Paginated submission review summary for a survey owner or verified admin (S4-03).
 */
public record SurveySubmissionsPageResponse(
        Long surveyId,
        String surveyTitle,
        String surveyStatus,
        int targetResponses,
        int currentResponses,
        long pendingCount,
        long manualReviewCount,
        long approvedCount,
        long rejectedCount,
        PagedResponse<SurveySubmissionReviewItem> page
) {}
