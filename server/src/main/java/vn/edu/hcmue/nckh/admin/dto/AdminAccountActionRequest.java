package vn.edu.hcmue.nckh.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AdminAccountActionRequest(
        @NotBlank(message = "Vui lòng nhập lý do thực hiện")
        @Size(min = 3, max = 500, message = "Lý do phải từ 3 đến 500 ký tự")
        String reason
) {}
