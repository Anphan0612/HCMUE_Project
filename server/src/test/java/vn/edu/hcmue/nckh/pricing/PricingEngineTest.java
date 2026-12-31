package vn.edu.hcmue.nckh.pricing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.pricing.dto.PricingConfigResponse;
import vn.edu.hcmue.nckh.pricing.dto.PricingQuoteRequest;
import vn.edu.hcmue.nckh.pricing.dto.PricingQuoteResponse;
import vn.edu.hcmue.nckh.pricing.dto.PublicPricingConfigResponse;
import vn.edu.hcmue.nckh.pricing.dto.UpdatePricingConfigRequest;
import vn.edu.hcmue.nckh.survey.Survey;
import vn.edu.hcmue.nckh.survey.dto.SurveyResponse;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PricingEngineTest {

    private final PricingEngine engine = new PricingEngine();

    private PricingConfigRecord defaultConfig() {
        return new PricingConfigRecord(
                1L, 1, true, "VND",
                5, 10, 20,
                5_000L, 10_000L, 20_000L,
                6_000, "HALF_UP_1_VND",
                "Baseline PRD 5.2",
                null, null, Instant.EPOCH
        );
    }

    @ParameterizedTest
    @CsvSource({
            "1, 10, S, 5000, 3000, 2000, 50000, 30000, 20000",
            "5, 10, S, 5000, 3000, 2000, 50000, 30000, 20000",
            "6, 20, M, 10000, 6000, 4000, 200000, 120000, 80000",
            "10, 20, M, 10000, 6000, 4000, 200000, 120000, 80000",
            "11, 15, L, 20000, 12000, 8000, 300000, 180000, 120000",
            "20, 100000, L, 20000, 12000, 8000, 2000000000, 1200000000, 800000000"
    })
    void calculatesTierBoundariesWithExactIntegerMath(
            int durationMinutes,
            int targetResponses,
            String expectedTier,
            long expectedP,
            long expectedR,
            long expectedF,
            long expectedTotalP,
            long expectedTotalR,
            long expectedTotalF
    ) {
        PricingQuote quote = engine.calculateQuote(defaultConfig(), durationMinutes, targetResponses);

        assertThat(quote.pricingConfigVersion()).isEqualTo(1);
        assertThat(quote.tier().name()).isEqualTo(expectedTier);
        assertThat(quote.currencyCode()).isEqualTo("VND");
        assertThat(quote.roundingMode()).isEqualTo("HALF_UP_1_VND");
        assertThat(quote.releaseMode()).isEqualTo("SIMULATED");
        assertThat(quote.pricePerResponse()).isEqualTo(expectedP);
        assertThat(quote.rewardPerResponse()).isEqualTo(expectedR);
        assertThat(quote.platformFeePerResponse()).isEqualTo(expectedF);
        assertThat(quote.totalBudget()).isEqualTo(expectedTotalP);
        assertThat(quote.totalRewardBudget()).isEqualTo(expectedTotalR);
        assertThat(quote.totalPlatformFee()).isEqualTo(expectedTotalF);
        assertThat(quote.rewardPerResponse() + quote.platformFeePerResponse()).isEqualTo(quote.pricePerResponse());
        assertThat(quote.totalRewardBudget() + quote.totalPlatformFee()).isEqualTo(quote.totalBudget());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -30})
    void rejectsNonPositiveDuration(int durationMinutes) {
        assertThatThrownBy(() -> engine.calculateQuote(defaultConfig(), durationMinutes, 10))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo("INVALID_DURATION");
                });
    }

    @ParameterizedTest
    @ValueSource(ints = {21, 25, 120})
    void rejectsDurationsExceedingTwentyMinutes(int durationMinutes) {
        assertThatThrownBy(() -> engine.calculateQuote(defaultConfig(), durationMinutes, 10))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo("DURATION_NOT_SUPPORTED");
                    assertThat(be.getMessage()).contains("20 phút");
                });
    }

    @Test
    void rejectsDurationExceedingConfiguredTierLCutoffBelowTwenty() {
        PricingConfigRecord cappedConfig = new PricingConfigRecord(
                3L, 3, true, "VND",
                5, 10, 15,
                5_000L, 10_000L, 20_000L,
                6_000, "HALF_UP_1_VND",
                "Tighter L cap",
                null, null, Instant.EPOCH
        );

        assertThatThrownBy(() -> engine.calculateQuote(cappedConfig, 16, 10))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo("DURATION_NOT_SUPPORTED");
                    assertThat(be.getMessage()).contains("15 phút").doesNotContain("trên 20 phút");
                });
    }

    @Test
    void rejectsMissingConfigNonPositivePriceAndOutOfRangeBps() {
        assertThatThrownBy(() -> engine.calculateQuote(null, 5, 10))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("PRICING_CONFIG_MISSING"));

        PricingConfigRecord zeroPriceConfig = new PricingConfigRecord(
                4L, 4, true, "VND",
                5, 10, 20,
                0L, 10_000L, 20_000L,
                6_000, "HALF_UP_1_VND",
                "Zero price test",
                null, null, Instant.EPOCH
        );
        assertThatThrownBy(() -> engine.calculateQuote(zeroPriceConfig, 5, 10))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_PRICING_CONFIG"));

        assertThatThrownBy(() -> engine.calculateRewardPerResponse(5_000L, -1))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_PRICING_CONFIG"));
        assertThatThrownBy(() -> engine.calculateRewardPerResponse(5_000L, 10_001))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_PRICING_CONFIG"));
    }

    @Test
    void calculatesMaximumValidBoundaryWithoutOverflow() {
        PricingConfigRecord maxConfig = new PricingConfigRecord(
                5L, 5, true, "VND",
                5, 10, 20,
                10_000_000L, 10_000_000L, 10_000_000L,
                6_000, "HALF_UP_1_VND",
                "Max valid boundary",
                null, null, Instant.EPOCH
        );

        PricingQuote quote = engine.calculateQuote(maxConfig, 20, 100_000);
        assertThat(quote.totalBudget()).isEqualTo(1_000_000_000_000L);
        assertThat(quote.totalRewardBudget()).isEqualTo(600_000_000_000L);
        assertThat(quote.totalPlatformFee()).isEqualTo(400_000_000_000L);
    }

    @Test
    void rejectsTargetResponsesOutsideAllowedBounds() {
        assertThatThrownBy(() -> engine.calculateQuote(defaultConfig(), 5, 9))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_TARGET_RESPONSES"));

        assertThatThrownBy(() -> engine.calculateQuote(defaultConfig(), 5, 100_001))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("TARGET_RESPONSES_EXCEEDS_LIMIT"));
    }

    @ParameterizedTest
    @CsvSource({
            "5001, 6000, 3001, 2000",
            "6001, 10000, 6001, 0",
            "1, 5000, 1, 0",
            "1, 4999, 0, 1",
            "9999, 5555, 5554, 4445",
            "12001, 6500, 7801, 4200",
            "5000, 0, 0, 5000"
    })
    void appliesExactHalfUpOneVndRoundingWithoutHiddenThousandRounding(
            long price,
            int rewardRateBps,
            long expectedReward,
            long expectedFee
    ) {
        long reward = engine.calculateRewardPerResponse(price, rewardRateBps);
        long fee = engine.calculatePlatformFeePerResponse(price, reward);

        assertThat(reward).isEqualTo(expectedReward);
        assertThat(fee).isEqualTo(expectedFee);
        assertThat(reward + fee).isEqualTo(price);
    }

    @Test
    void computesExactTotalsForNonRoundQuote() {
        PricingConfigRecord v2 = new PricingConfigRecord(
                2L, 2, true, "VND",
                5, 10, 20,
                7_000L, 12_001L, 25_000L,
                6_500, "HALF_UP_1_VND",
                "Pilot rounding check",
                1L, "admin@example.invalid", Instant.EPOCH
        );

        PricingQuote quote = engine.calculateQuote(v2, 10, 20);

        assertThat(quote.tier()).isEqualTo(PricingTier.M);
        assertThat(quote.pricePerResponse()).isEqualTo(12_001L);
        assertThat(quote.rewardPerResponse()).isEqualTo(7_801L);
        assertThat(quote.platformFeePerResponse()).isEqualTo(4_200L);
        assertThat(quote.totalBudget()).isEqualTo(240_020L);
        assertThat(quote.totalRewardBudget()).isEqualTo(156_020L);
        assertThat(quote.totalPlatformFee()).isEqualTo(84_000L);
    }

    @Test
    void guardsAgainstLongMultiplicationOverflow() {
        PricingConfigRecord hugeConfig = new PricingConfigRecord(
                99L, 99, true, "VND",
                5, 10, 20,
                Long.MAX_VALUE / 5L, Long.MAX_VALUE / 5L, Long.MAX_VALUE / 5L,
                6_000, "HALF_UP_1_VND",
                "Overflow guard test",
                null, null, Instant.EPOCH
        );

        assertThatThrownBy(() -> engine.calculateQuote(hugeConfig, 5, 10))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo("AMOUNT_OVERFLOW");
                });
    }

    @Test
    void pricingTypesNeverUseFloatingPoint() {
        List<Class<?>> pricingTypes = List.of(
                PricingEngine.class,
                PricingConfigRecord.class,
                PricingQuote.class,
                PricingConfigResponse.class,
                PublicPricingConfigResponse.class,
                PricingQuoteRequest.class,
                PricingQuoteResponse.class,
                UpdatePricingConfigRequest.class,
                PricingConfigService.class,
                PricingController.class,
                AdminPricingController.class,
                Survey.class,
                SurveyResponse.class
        );

        for (Class<?> type : pricingTypes) {
            for (Field field : type.getDeclaredFields()) {
                assertThat(isFloatingPoint(field.getType()))
                        .as("Field %s.%s must not be floating-point", type.getSimpleName(), field.getName())
                        .isFalse();
            }
            if (type.isRecord()) {
                for (RecordComponent component : type.getRecordComponents()) {
                    assertThat(isFloatingPoint(component.getType()))
                            .as("Record component %s.%s must not be floating-point", type.getSimpleName(), component.getName())
                            .isFalse();
                }
            }
            for (Method method : type.getDeclaredMethods()) {
                assertThat(isFloatingPoint(method.getReturnType()))
                        .as("Method return %s.%s must not be floating-point", type.getSimpleName(), method.getName())
                        .isFalse();
                for (Class<?> param : method.getParameterTypes()) {
                    assertThat(isFloatingPoint(param))
                            .as("Method parameter %s.%s must not be floating-point", type.getSimpleName(), method.getName())
                            .isFalse();
                }
            }
        }
    }

    private static boolean isFloatingPoint(Class<?> type) {
        return type == float.class || type == Float.class || type == double.class || type == Double.class;
    }
}
