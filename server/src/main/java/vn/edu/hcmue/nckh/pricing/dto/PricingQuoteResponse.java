package vn.edu.hcmue.nckh.pricing.dto;

import vn.edu.hcmue.nckh.pricing.PricingQuote;

public record PricingQuoteResponse(
        Long pricingConfigId,
        int pricingConfigVersion,
        String pricingTier,
        int durationMinutes,
        int targetResponses,
        String currencyCode,
        String roundingMode,
        int rewardRateBps,
        long pricePerResponse,
        long rewardPerResponse,
        long platformFeePerResponse,
        long totalBudget,
        long totalRewardBudget,
        long totalPlatformFee,
        String releaseMode
) {
    public static PricingQuoteResponse from(PricingQuote quote) {
        return new PricingQuoteResponse(
                quote.pricingConfigId(),
                quote.pricingConfigVersion(),
                quote.tier().name(),
                quote.durationMinutes(),
                quote.targetResponses(),
                quote.currencyCode(),
                quote.roundingMode(),
                quote.rewardRateBps(),
                quote.pricePerResponse(),
                quote.rewardPerResponse(),
                quote.platformFeePerResponse(),
                quote.totalBudget(),
                quote.totalRewardBudget(),
                quote.totalPlatformFee(),
                quote.releaseMode()
        );
    }
}
