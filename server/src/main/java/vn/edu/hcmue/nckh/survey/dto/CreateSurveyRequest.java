package vn.edu.hcmue.nckh.survey.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/**
 * Request payload for creating or updating a survey draft (S3-03).
 * Deep validation (HTTPS URL rules, title/purpose/consent bounds, deadline lead time)
 * runs inside SurveyService AFTER ownership checks so cross-user attempts always return 403.
 */
public record CreateSurveyRequest(
        @NotBlank(message = "Tiêu đề khảo sát không được để trống")
        String title,

        String description,

        String researchPurpose,

        String consentText,

        @NotBlank(message = "Liên kết form khảo sát (Google Forms/Microsoft Forms) không được để trống")
        String externalFormUrl,

        @NotNull(message = "Thời lượng ước tính không được để trống")
        @Min(value = 1, message = "Thời lượng tối thiểu 1 phút")
        Integer durationMinutes,

        @NotNull(message = "Số lượng mẫu cần thu thập không được để trống")
        @Min(value = 10, message = "Cần thu thập tối thiểu 10 mẫu")
        Integer targetResponses,

        Long researchGroupId,
        String targetFaculty,
        String targetMajor,
        Integer targetAcademicYear,
        Integer targetBatch,
        Instant deadlineAt,
        String secretCompletionCode
) {}
