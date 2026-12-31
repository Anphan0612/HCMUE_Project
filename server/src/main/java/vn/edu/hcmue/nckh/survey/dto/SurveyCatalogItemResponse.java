package vn.edu.hcmue.nckh.survey.dto;

import java.time.Instant;
import java.util.List;

/**
 * Student-facing catalog item DTO for ACTIVE surveys only.
 * Strictly omits secretCompletionCode, creator email, and internal moderation fields.
 */
public record SurveyCatalogItemResponse(
        Long id,
        String title,
        String description,
        String researchPurpose,
        String consentText,
        String externalFormUrl,
        Integer durationMinutes,
        Integer targetResponses,
        Integer currentResponses,
        Integer remainingSlots,
        Long rewardPerResponse,
        String pricingTier,
        String status,
        String targetFaculty,
        String targetMajor,
        Integer targetAcademicYear,
        Integer targetBatch,
        Instant deadlineAt,
        Boolean deadlinePassed,
        Instant approvedAt,
        Instant createdAt,
        String creatorDisplayName,
        String researchGroupName,
        String researchGroupAdvisor,
        Boolean ownSurvey,
        Boolean eligibleByProfile,
        List<String> eligibilityReasons,
        Boolean acceptingParticipation,
        String participationBlockReason,
        String releaseMode
) {}
