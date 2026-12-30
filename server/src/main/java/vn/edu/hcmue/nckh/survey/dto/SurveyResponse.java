package vn.edu.hcmue.nckh.survey.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.hcmue.nckh.survey.Survey;
import java.time.Instant;

/**
 * Explicit Survey response DTO preventing accidental exposure of secretCompletionCode
 * to non-creator students.
 */
public record SurveyResponse(
        Long id,
        Long creatorId,
        String title,
        String description,
        String externalFormUrl,
        Integer durationMinutes,
        Integer targetResponses,
        Integer currentResponses,
        Long pricePerResponse,
        Long rewardPerResponse,
        Long totalBudget,
        String status,
        String targetFaculty,
        Integer targetBatch,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String secretCompletionCode,
        Instant createdAt,
        Instant updatedAt
) {
    public static SurveyResponse from(Survey survey, boolean includeSecretCode) {
        return new SurveyResponse(
                survey.getId(),
                survey.getCreatorId(),
                survey.getTitle(),
                survey.getDescription(),
                survey.getExternalFormUrl(),
                survey.getDurationMinutes(),
                survey.getTargetResponses(),
                survey.getCurrentResponses(),
                survey.getPricePerResponse(),
                survey.getRewardPerResponse(),
                survey.getTotalBudget(),
                survey.getStatus(),
                survey.getTargetFaculty(),
                survey.getTargetBatch(),
                includeSecretCode ? survey.getSecretCompletionCode() : null,
                survey.getCreatedAt(),
                survey.getUpdatedAt()
        );
    }
}
