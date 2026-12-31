package vn.edu.hcmue.nckh.pricing;

import java.time.Instant;

/**
 * Immutable read projection of a versioned pricing_configs row.
 * All monetary amounts use integer VND (long) and basis points (int).
 */
public record PricingConfigRecord(
        Long id,
        int version,
        boolean active,
        String currencyCode,
        int tierSMaxMinutes,
        int tierMMaxMinutes,
        int tierLMaxMinutes,
        long priceSVnd,
        long priceMVnd,
        long priceLVnd,
        int rewardRateBps,
        String roundingMode,
        String changeReason,
        Long createdBy,
        String createdByEmail,
        Instant createdAt
) {}
