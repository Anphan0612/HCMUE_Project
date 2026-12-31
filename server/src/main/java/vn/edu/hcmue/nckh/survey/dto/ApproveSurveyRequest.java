package vn.edu.hcmue.nckh.survey.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ApproveSurveyRequest(
        @NotBlank(message = "Thiếu khóa chống lặp (idempotencyKey)")
        @Size(max = 128, message = "Khóa chống lặp không được vượt quá 128 ký tự")
        String idempotencyKey,

        @Size(max = 500, message = "Ghi chú phê duyệt không được vượt quá 500 ký tự")
        String note
) {}
