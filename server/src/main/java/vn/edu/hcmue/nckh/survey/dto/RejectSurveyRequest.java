package vn.edu.hcmue.nckh.survey.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RejectSurveyRequest(
        @NotBlank(message = "Lý do từ chối khảo sát không được để trống")
        @Size(min = 10, max = 500, message = "Lý do từ chối khảo sát phải từ 10 đến 500 ký tự")
        String reason
) {}
