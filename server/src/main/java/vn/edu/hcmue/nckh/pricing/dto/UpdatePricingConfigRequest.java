package vn.edu.hcmue.nckh.pricing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record UpdatePricingConfigRequest(
        @NotNull(message = "Giá bậc S không được để trống")
        Long priceSVnd,

        @NotNull(message = "Giá bậc M không được để trống")
        Long priceMVnd,

        @NotNull(message = "Giá bậc L không được để trống")
        Long priceLVnd,

        @NotNull(message = "Tỷ lệ thưởng (basis points) không được để trống")
        Integer rewardRateBps,

        Integer tierSMaxMinutes,
        Integer tierMMaxMinutes,
        Integer tierLMaxMinutes,

        @NotBlank(message = "Lý do cập nhật bảng giá không được để trống")
        String reason
) {}
