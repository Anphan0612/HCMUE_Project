package vn.edu.hcmue.nckh.wallet.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record AdminTestCreditRequest(
        @NotNull(message = "Mã người dùng nhận số dư không được để trống")
        Long targetUserId,

        @NotNull(message = "Số tiền VND không được để trống")
        Long amountVnd,

        @NotBlank(message = "Lý do cấp số dư thử nghiệm không được để trống")
        String reason,

        @NotBlank(message = "Khóa chống lặp (idempotencyKey) không được để trống")
        String idempotencyKey
) {}
