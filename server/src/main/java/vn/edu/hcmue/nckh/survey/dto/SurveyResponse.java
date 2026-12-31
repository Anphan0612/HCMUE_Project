package vn.edu.hcmue.nckh.survey.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.hcmue.nckh.pricing.PricingEngine;
import vn.edu.hcmue.nckh.survey.Survey;
import java.time.Instant;

/**
 * Explicit Survey response DTO preventing accidental exposure of secretCompletionCode
 * to non-creator students.
 */
public record SurveyResponse(
        Long id,
        Long creatorId,
        Long researchGroupId,
        String title,
        String description,
        String researchPurpose,
        String consentText,
        String externalFormUrl,
        Integer durationMinutes,
        Integer targetResponses,
        Integer currentResponses,
        Long pricePerResponse,
        Long rewardPerResponse,
        Long platformFeePerResponse,
        Long totalBudget,
        String pricingTier,
        Integer pricingConfigVersion,
        Integer rewardRateBpsSnapshot,
        Instant pricingSnapshotAt,
        String status,
        String targetFaculty,
        String targetMajor,
        Integer targetAcademicYear,
        Integer targetBatch,
        Instant deadlineAt,
        Instant submittedAt,
        Instant quoteConfirmedAt,
        Long quoteConfirmedBudgetVnd,
        Instant approvedAt,
        Long approvalHoldId,
        Instant rejectedAt,
        String rejectionReason,
        Instant cancelledAt,
        String releaseMode,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String secretCompletionCode,
        Instant createdAt,
        Instant updatedAt
) {
    public static SurveyResponse from(Survey survey, boolean includeSecretCode) {
        Long platformFee = survey.getPlatformFeePerResponse() != null
                ? survey.getPlatformFeePerResponse()
                : Math.subtractExact(survey.getPricePerResponse(), survey.getRewardPerResponse());
        return new SurveyResponse(
                survey.getId(),
                survey.getCreatorId(),
                survey.getResearchGroupId(),
                survey.getTitle(),
                survey.getDescription(),
                survey.getResearchPurpose(),
                survey.getConsentText(),
                survey.getExternalFormUrl(),
                survey.getDurationMinutes(),
                survey.getTargetResponses(),
                survey.getCurrentResponses(),
                survey.getPricePerResponse(),
                survey.getRewardPerResponse(),
                platformFee,
                survey.getTotalBudget(),
                survey.getPricingTier(),
                survey.getPricingConfigVersion(),
                survey.getRewardRateBpsSnapshot(),
                survey.getPricingSnapshotAt(),
                survey.getStatus(),
                survey.getTargetFaculty(),
                survey.getTargetMajor(),
                survey.getTargetAcademicYear(),
                survey.getTargetBatch(),
                survey.getDeadlineAt(),
                survey.getSubmittedAt(),
                survey.getQuoteConfirmedAt(),
                survey.getQuoteConfirmedBudgetVnd(),
                survey.getApprovedAt(),
                survey.getApprovalHoldId(),
                survey.getRejectedAt(),
                survey.getRejectionReason(),
                survey.getCancelledAt(),
                PricingEngine.RELEASE_MODE_SIMULATED,
                includeSecretCode ? survey.getSecretCompletionCode() : null,
                survey.getCreatedAt(),
                survey.getUpdatedAt()
        );
    }
}
