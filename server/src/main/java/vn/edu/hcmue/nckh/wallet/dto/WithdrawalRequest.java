package vn.edu.hcmue.nckh.wallet.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record WithdrawalRequest(
        @NotNull(message = "Số tiền rút không được để trống")
        Long amountVnd,

        @NotBlank(message = "Thông tin tài khoản nhận không được để trống")
        String bankInfo,

        @NotBlank(message = "Khóa chống lặp (idempotencyKey) không được để trống")
        String idempotencyKey
) {}
