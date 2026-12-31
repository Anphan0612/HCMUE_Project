package vn.edu.hcmue.nckh.wallet.dto;

import jakarta.validation.constraints.NotBlank;

public record ReverseJournalRequest(
        @NotBlank(message = "Lý do tạo bút toán bù không được để trống")
        String reason,

        @NotBlank(message = "Khóa chống lặp (idempotencyKey) không được để trống")
        String idempotencyKey
) {}
