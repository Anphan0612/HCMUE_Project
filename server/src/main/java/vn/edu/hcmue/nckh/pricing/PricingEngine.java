package vn.edu.hcmue.nckh.pricing;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.math.BigInteger;

/**
 * Pure integer VND pricing engine (zero floating-point arithmetic).
 * Uses BigInteger intermediate calculation for exact HALF_UP_1_VND rounding
 * and Math.subtractExact / Math.multiplyExact for strict overflow protection.
 */
@Component
public class PricingEngine {

    public static final int MAX_SUPPORTED_DURATION_MINUTES = 20;
    public static final int MIN_TARGET_RESPONSES = 10;
    public static final int MAX_TARGET_RESPONSES = 100_000;
    public static final long MIN_TIER_PRICE_VND = 1L;
    public static final long MAX_TIER_PRICE_VND = 10_000_000L;
    public static final int BPS_DENOMINATOR = 10_000;
    public static final int HALF_BPS = 5_000;
    public static final String CURRENCY_VND = "VND";
    public static final String ROUNDING_HALF_UP_1_VND = "HALF_UP_1_VND";
    public static final String RELEASE_MODE_SIMULATED = "SIMULATED";

    public long calculateRewardPerResponse(long pricePerResponse, int rewardRateBps) {
        if (pricePerResponse < 0L || rewardRateBps < 0 || rewardRateBps > BPS_DENOMINATOR) {
            throw new BusinessException(
                    "Tham số tính thưởng không hợp lệ.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PRICING_CONFIG"
            );
        }
        try {
            BigInteger numerator = BigInteger.valueOf(pricePerResponse)
                    .multiply(BigInteger.valueOf(rewardRateBps))
                    .add(BigInteger.valueOf(HALF_BPS));
            return numerator.divide(BigInteger.valueOf(BPS_DENOMINATOR)).longValueExact();
        } catch (ArithmeticException ex) {
            throw new BusinessException(
                    "Giá trị thưởng vượt quá giới hạn tính toán hợp lệ.",
                    HttpStatus.BAD_REQUEST,
                    "AMOUNT_OVERFLOW"
            );
        }
    }

    public long calculatePlatformFeePerResponse(long pricePerResponse, long rewardPerResponse) {
        if (rewardPerResponse < 0L || pricePerResponse < rewardPerResponse) {
            throw new BusinessException(
                    "Cấu hình giá và thưởng không hợp lệ.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PRICING_CONFIG"
            );
        }
        return Math.subtractExact(pricePerResponse, rewardPerResponse);
    }

    public PricingQuote calculateQuote(PricingConfigRecord config, int durationMinutes, int targetResponses) {
        if (config == null) {
            throw new BusinessException(
                    "Chưa tìm thấy cấu hình bảng giá đang áp dụng.",
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "PRICING_CONFIG_MISSING"
            );
        }
        if (durationMinutes < 1) {
            throw new BusinessException(
                    "Thời lượng ước tính phải tối thiểu 1 phút.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_DURATION"
            );
        }
        if (durationMinutes > MAX_SUPPORTED_DURATION_MINUTES) {
            throw new BusinessException(
                    "Chưa hỗ trợ khảo sát có thời lượng trên 20 phút khi chưa có chính sách giá tương ứng.",
                    HttpStatus.BAD_REQUEST,
                    "DURATION_NOT_SUPPORTED"
            );
        }
        if (durationMinutes > config.tierLMaxMinutes()) {
            throw new BusinessException(
                    "Thời lượng khảo sát vượt quá ngưỡng tối đa hiện hành (" + config.tierLMaxMinutes() + " phút).",
                    HttpStatus.BAD_REQUEST,
                    "DURATION_NOT_SUPPORTED"
            );
        }
        if (targetResponses < MIN_TARGET_RESPONSES) {
            throw new BusinessException(
                    "Cần thu thập tối thiểu 10 mẫu.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_TARGET_RESPONSES"
            );
        }
        if (targetResponses > MAX_TARGET_RESPONSES) {
            throw new BusinessException(
                    "Số lượng mẫu vượt quá giới hạn tối đa " + MAX_TARGET_RESPONSES + " mẫu.",
                    HttpStatus.BAD_REQUEST,
                    "TARGET_RESPONSES_EXCEEDS_LIMIT"
            );
        }

        final PricingTier tier;
        final long pricePerResponse;
        if (durationMinutes <= config.tierSMaxMinutes()) {
            tier = PricingTier.S;
            pricePerResponse = config.priceSVnd();
        } else if (durationMinutes <= config.tierMMaxMinutes()) {
            tier = PricingTier.M;
            pricePerResponse = config.priceMVnd();
        } else {
            tier = PricingTier.L;
            pricePerResponse = config.priceLVnd();
        }

        if (pricePerResponse <= 0L) {
            throw new BusinessException(
                    "Đơn giá bậc " + tier + " không hợp lệ.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PRICING_CONFIG"
            );
        }

        try {
            long rewardPerResponse = calculateRewardPerResponse(pricePerResponse, config.rewardRateBps());
            long platformFeePerResponse = calculatePlatformFeePerResponse(pricePerResponse, rewardPerResponse);
            long sampleCount = targetResponses;
            long totalBudget = Math.multiplyExact(pricePerResponse, sampleCount);
            long totalRewardBudget = Math.multiplyExact(rewardPerResponse, sampleCount);
            long totalPlatformFee = Math.multiplyExact(platformFeePerResponse, sampleCount);
            if (Math.addExact(totalRewardBudget, totalPlatformFee) != totalBudget) {
                throw new IllegalStateException("Pricing invariant violated: totalReward + totalFee != totalBudget");
            }

            return new PricingQuote(
                    config.id(),
                    config.version(),
                    tier,
                    durationMinutes,
                    targetResponses,
                    CURRENCY_VND,
                    ROUNDING_HALF_UP_1_VND,
                    config.rewardRateBps(),
                    pricePerResponse,
                    rewardPerResponse,
                    platformFeePerResponse,
                    totalBudget,
                    totalRewardBudget,
                    totalPlatformFee,
                    RELEASE_MODE_SIMULATED
            );
        } catch (ArithmeticException ex) {
            throw new BusinessException(
                    "Tổng ngân sách vượt quá giới hạn tính toán hợp lệ.",
                    HttpStatus.BAD_REQUEST,
                    "AMOUNT_OVERFLOW"
            );
        }
    }
}
