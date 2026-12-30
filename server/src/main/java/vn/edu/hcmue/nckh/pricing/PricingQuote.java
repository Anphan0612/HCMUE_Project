package vn.edu.hcmue.nckh.pricing;

/**
 * Immutable integer-VND quote computed from a specific pricing configuration version.
 * Invariant: pricePerResponse == rewardPerResponse + platformFeePerResponse
 * and totalBudget == totalRewardBudget + totalPlatformFee.
 */
public record PricingQuote(
        Long pricingConfigId,
        int pricingConfigVersion,
        PricingTier tier,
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
) {}
