package vn.edu.hcmue.nckh.pricing.dto;

import vn.edu.hcmue.nckh.pricing.PricingConfigRecord;
import vn.edu.hcmue.nckh.pricing.PricingEngine;

import java.time.Instant;

public record PricingConfigResponse(
        Long id,
        int version,
        boolean active,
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
        long tierLPlatformFeeVnd,
        String changeReason,
        Long createdBy,
        String createdByEmail,
        Instant createdAt
) {
    public static PricingConfigResponse from(PricingConfigRecord config, PricingEngine engine) {
        long rewardS = engine.calculateRewardPerResponse(config.priceSVnd(), config.rewardRateBps());
        long feeS = engine.calculatePlatformFeePerResponse(config.priceSVnd(), rewardS);
        long rewardM = engine.calculateRewardPerResponse(config.priceMVnd(), config.rewardRateBps());
        long feeM = engine.calculatePlatformFeePerResponse(config.priceMVnd(), rewardM);
        long rewardL = engine.calculateRewardPerResponse(config.priceLVnd(), config.rewardRateBps());
        long feeL = engine.calculatePlatformFeePerResponse(config.priceLVnd(), rewardL);

        return new PricingConfigResponse(
                config.id(),
                config.version(),
                config.active(),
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
                feeL,
                config.changeReason(),
                config.createdBy(),
                config.createdByEmail(),
                config.createdAt()
        );
    }
}
