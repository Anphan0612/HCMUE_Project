package vn.edu.hcmue.nckh.pricing;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.pricing.dto.PricingConfigResponse;
import vn.edu.hcmue.nckh.pricing.dto.PricingQuoteRequest;
import vn.edu.hcmue.nckh.pricing.dto.PricingQuoteResponse;

@RestController
@RequestMapping("/api/pricing")
@Tag(name = "Pricing", description = "Bảng giá hiện hành và báo giá khảo sát bằng số nguyên VND")
public class PricingController {

    private final PricingConfigService pricingConfigService;

    public PricingController(PricingConfigService pricingConfigService) {
        this.pricingConfigService = pricingConfigService;
    }

    @GetMapping("/active")
    @Operation(summary = "Xem cấu hình bảng giá S/M/L đang áp dụng")
    public ResponseEntity<ApiResponse<PricingConfigResponse>> getActivePricing() {
        return ResponseEntity.ok(ApiResponse.ok(pricingConfigService.getActiveConfig()));
    }

    @PostMapping("/quote")
    @Operation(summary = "Báo giá khảo sát theo bảng giá đang áp dụng (số nguyên VND, không dùng float)")
    public ResponseEntity<ApiResponse<PricingQuoteResponse>> quoteSurvey(
            @Valid @RequestBody PricingQuoteRequest request
    ) {
        PricingQuote quote = pricingConfigService.quoteForActiveConfig(
                request.durationMinutes(),
                request.targetResponses()
        );
        return ResponseEntity.ok(ApiResponse.ok(PricingQuoteResponse.from(quote)));
    }
}
