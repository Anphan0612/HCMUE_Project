package vn.edu.hcmue.nckh.wallet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.wallet.dto.WalletSummaryResponse;
import vn.edu.hcmue.nckh.wallet.dto.WithdrawalRequest;

@RestController
@RequestMapping("/api/wallet")
@Tag(name = "Wallet", description = "Xem ví mô phỏng, khoản tạm giữ và lịch sử giao dịch (chỉ trả DTO)")
public class WalletController {

    private final WalletService walletService;

    public WalletController(WalletService walletService) {
        this.walletService = walletService;
    }

    @GetMapping("/me")
    @Operation(summary = "Lấy thông tin ví hiện tại và lịch sử giao dịch mô phỏng")
    public ResponseEntity<ApiResponse<WalletSummaryResponse>> getMyWallet(
            @AuthenticationPrincipal User currentUser
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        return ResponseEntity.ok(ApiResponse.ok(walletService.getWalletSummary(principal.getId())));
    }

    @GetMapping("/{userId}")
    @Operation(summary = "Lấy thông tin ví và lịch sử giao dịch sổ cái (chính chủ)")
    public ResponseEntity<ApiResponse<WalletSummaryResponse>> getWallet(
            @PathVariable Long userId,
            @AuthenticationPrincipal User currentUser
    ) {
        PrincipalAssertions.requireSameUser(currentUser, userId);
        return ResponseEntity.ok(ApiResponse.ok(walletService.getWalletSummary(currentUser.getId())));
    }

    @PostMapping("/{userId}/topup")
    @Operation(summary = "Tự nạp tiền đã bị vô hiệu hóa; số dư thử nghiệm chỉ cấp qua công cụ Admin có audit (S3-02)")
    public ResponseEntity<ApiResponse<Void>> topup(
            @PathVariable Long userId,
            @RequestParam(required = false) Long amount,
            @AuthenticationPrincipal User currentUser
    ) {
        PrincipalAssertions.requireSameUser(currentUser, userId);
        throw new BusinessException(
                "Tự nạp tiền không được hỗ trợ ở chế độ mô phỏng. Vui lòng dùng công cụ cấp số dư thử nghiệm của quản trị viên có ghi nhận audit.",
                HttpStatus.FORBIDDEN,
                "SELF_TOPUP_DISABLED"
        );
    }

    @PostMapping("/{userId}/withdraw")
    @Operation(summary = "Yêu cầu rút tiền thưởng mô phỏng qua JSON body có idempotency (Tối thiểu 30.000 VNĐ)")
    public ResponseEntity<ApiResponse<WalletSummaryResponse>> withdraw(
            @PathVariable Long userId,
            @Valid @RequestBody WithdrawalRequest request,
            @AuthenticationPrincipal User currentUser
    ) {
        PrincipalAssertions.requireSameUser(currentUser, userId);
        walletService.requestWithdrawal(
                currentUser.getId(),
                request.amountVnd(),
                request.bankInfo(),
                request.idempotencyKey()
        );
        WalletSummaryResponse summary = walletService.getWalletSummary(currentUser.getId());
        return ResponseEntity.ok(ApiResponse.ok(summary, "Yêu cầu rút thưởng mô phỏng đã được ghi nhận."));
    }
}
