package vn.edu.hcmue.nckh.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AdminMfaCodeRequest(
        @NotBlank(message = "Vui lòng nhập mã xác thực MFA")
        @Size(max = 32, message = "Mã xác thực không hợp lệ")
        String code
) {}
