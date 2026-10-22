package vn.edu.hcmue.nckh.survey.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record CreateSurveyRequest(
        @NotBlank(message = "Tiêu đề khảo sát không được để trống")
        String title,

        String description,

        @NotBlank(message = "Liên kết form khảo sát (Google Forms/Microsoft Forms) không được để trống")
        String externalFormUrl,

        @NotNull(message = "Thời lượng ước tính không được để trống")
        @Min(value = 1, message = "Thời lượng tối thiểu 1 phút")
        Integer durationMinutes,

        @NotNull(message = "Số lượng mẫu cần thu thập không được để trống")
        @Min(value = 10, message = "Cần thu thập tối thiểu 10 mẫu")
        Integer targetResponses,

        String targetFaculty,
        Integer targetBatch,
        String secretCompletionCode
) {}
