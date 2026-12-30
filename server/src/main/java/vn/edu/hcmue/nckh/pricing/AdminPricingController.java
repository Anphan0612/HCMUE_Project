package vn.edu.hcmue.nckh.pricing;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.hcmue.nckh.admin.dto.PagedResponse;
import vn.edu.hcmue.nckh.auth.ClientIpResolver;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.pricing.dto.PricingConfigResponse;
import vn.edu.hcmue.nckh.pricing.dto.UpdatePricingConfigRequest;
import vn.edu.hcmue.nckh.user.User;

@RestController
@RequestMapping("/api/admin/pricing")
@Tag(name = "Admin Pricing", description = "Cấu hình bảng giá S/M/L theo phiên bản và tỷ lệ thưởng (chỉ ROLE_ADMIN đã qua MFA)")
public class AdminPricingController {

    private final PricingConfigService pricingConfigService;
    private final ClientIpResolver clientIpResolver;

    public AdminPricingController(
            PricingConfigService pricingConfigService,
            ClientIpResolver clientIpResolver
    ) {
        this.pricingConfigService = pricingConfigService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping
    @Operation(summary = "Xem bảng giá hiện hành")
    public ResponseEntity<ApiResponse<PricingConfigResponse>> getActivePricing() {
        return ResponseEntity.ok(ApiResponse.ok(pricingConfigService.getActiveConfig()));
    }

    @PutMapping
    @Operation(summary = "Phát hành phiên bản bảng giá mới (không ảnh hưởng snapshot khảo sát cũ)")
    public ResponseEntity<ApiResponse<PricingConfigResponse>> updatePricing(
            @Valid @RequestBody UpdatePricingConfigRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        PricingConfigResponse updated = pricingConfigService.updateActiveConfig(
                currentUser,
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                updated,
                "Đã cập nhật bảng giá phiên bản mới. Các khảo sát đã tạo trước đó vẫn giữ nguyên cam kết giá cũ."
        ));
    }

    @GetMapping("/history")
    @Operation(summary = "Xem lịch sử phiên bản bảng giá (phân trang)")
    public ResponseEntity<ApiResponse<PagedResponse<PricingConfigResponse>>> getPricingHistory(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiResponse.ok(pricingConfigService.listConfigHistory(page, size)));
    }
}
