package vn.edu.hcmue.nckh.pricing.dto;

import jakarta.validation.constraints.NotNull;

public record PricingQuoteRequest(
        @NotNull(message = "Thời lượng ước tính không được để trống")
        Integer durationMinutes,

        @NotNull(message = "Số lượng mẫu không được để trống")
        Integer targetResponses
) {}
