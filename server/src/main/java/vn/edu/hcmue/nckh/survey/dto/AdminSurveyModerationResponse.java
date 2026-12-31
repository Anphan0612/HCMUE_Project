package vn.edu.hcmue.nckh.survey.dto;

import java.time.Instant;

/**
 * Admin moderation DTO for S3-04 queue & decisions.
 * Explicitly omits secretCompletionCode to keep completion codes confidential to the creator.
 */
public record AdminSurveyModerationResponse(
        Long id,
        Long creatorId,
        String creatorEmail,
        String creatorFullName,
        long creatorAvailableBalanceVnd,
        Long researchGroupId,
        String title,
        String description,
        String researchPurpose,
        String consentText,
        String externalFormUrl,
        String externalFormHost,
        boolean knownFormProvider,
        boolean punycodeHost,
        int durationMinutes,
        int targetResponses,
        long pricePerResponse,
        long rewardPerResponse,
        long platformFeePerResponse,
        long totalBudget,
        String pricingTier,
        Integer pricingConfigVersion,
        Integer rewardRateBpsSnapshot,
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
        Long approvedBy,
        String approvedByEmail,
        String approvalNote,
        Long approvalHoldId,
        Long approvalJournalId,
        Instant rejectedAt,
        Long rejectedBy,
        String rejectedByEmail,
        String rejectionReason,
        String releaseMode,
        Instant createdAt,
        Instant updatedAt
) {}
