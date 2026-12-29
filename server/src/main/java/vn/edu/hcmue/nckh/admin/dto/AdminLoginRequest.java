package vn.edu.hcmue.nckh.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AdminLoginRequest(
        @NotBlank(message = "Email không được để trống")
        String email,
        @NotBlank(message = "Mật khẩu không được để trống")
        @Size(max = 200, message = "Mật khẩu vượt quá độ dài cho phép")
        String password
) {}
