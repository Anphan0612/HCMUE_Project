package vn.edu.hcmue.nckh.pricing.dto;

import vn.edu.hcmue.nckh.pricing.PricingConfigRecord;
import vn.edu.hcmue.nckh.pricing.PricingEngine;

/**
 * Business-facing pricing DTO returned by GET /api/pricing/active.
 * Explicitly omits admin identity and internal audit metadata
 * (createdBy, createdByEmail, changeReason) to prevent admin login email disclosure.
 */
public record PublicPricingConfigResponse(
        Long id,
        int version,
        String currencyCode,
        String roundingMode,
        String releaseMode,
        int maxSupportedDurationMinutes,
        int tierSMaxMinutes,
        int tierMMaxMinutes,
        int tierLMaxMinutes,
        long priceSVnd,
        long priceMVnd,
        long priceLVnd,
        int rewardRateBps,
        long tierSRewardVnd,
        long tierSPlatformFeeVnd,
        long tierMRewardVnd,
        long tierMPlatformFeeVnd,
        long tierLRewardVnd,
        long tierLPlatformFeeVnd
) {
    public static PublicPricingConfigResponse from(PricingConfigRecord config, PricingEngine engine) {
        long rewardS = engine.calculateRewardPerResponse(config.priceSVnd(), config.rewardRateBps());
        long feeS = engine.calculatePlatformFeePerResponse(config.priceSVnd(), rewardS);
        long rewardM = engine.calculateRewardPerResponse(config.priceMVnd(), config.rewardRateBps());
        long feeM = engine.calculatePlatformFeePerResponse(config.priceMVnd(), rewardM);
        long rewardL = engine.calculateRewardPerResponse(config.priceLVnd(), config.rewardRateBps());
        long feeL = engine.calculatePlatformFeePerResponse(config.priceLVnd(), rewardL);

        return new PublicPricingConfigResponse(
                config.id(),
                config.version(),
                config.currencyCode(),
                config.roundingMode(),
                PricingEngine.RELEASE_MODE_SIMULATED,
                PricingEngine.MAX_SUPPORTED_DURATION_MINUTES,
                config.tierSMaxMinutes(),
                config.tierMMaxMinutes(),
                config.tierLMaxMinutes(),
                config.priceSVnd(),
                config.priceMVnd(),
                config.priceLVnd(),
                config.rewardRateBps(),
                rewardS,
                feeS,
                rewardM,
                feeM,
                rewardL,
                feeL
        );
    }
}
