package vn.edu.hcmue.nckh.wallet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.wallet.dto.WalletResponse;

import java.util.List;

@RestController
@RequestMapping("/api/wallet")
@Tag(name = "Wallet", description = "Quản lý ví tiền, nạp tiền ngân sách khảo sát, tạm giữ (Escrow) và rút thưởng")
public class WalletController {

    private final WalletService walletService;

    public WalletController(WalletService walletService) {
        this.walletService = walletService;
    }

    @GetMapping("/{userId}")
    @Operation(summary = "Lấy thông tin ví và lịch sử giao dịch sổ cái")
    public ResponseEntity<ApiResponse<WalletResponse>> getWallet(
            @PathVariable Long userId,
            @AuthenticationPrincipal User currentUser
    ) {
        PrincipalAssertions.requireSameUser(currentUser, userId);
        Wallet wallet = walletService.getOrCreateWallet(currentUser.getId());
        List<Transaction> transactions = walletService.getTransactions(wallet.getId());

        WalletResponse res = new WalletResponse(
                wallet.getId(),
                wallet.getUserId(),
                wallet.getAvailableBalance(),
                wallet.getPendingBalance(),
                wallet.getTotalEarned(),
                transactions
        );
        return ResponseEntity.ok(ApiResponse.ok(res));
    }

    @PostMapping("/{userId}/topup")
    @Operation(summary = "Nạp tiền vào ví người đăng khảo sát (Mô phỏng Webhook PayOS/VietQR)")
    public ResponseEntity<ApiResponse<Wallet>> topup(
            @PathVariable Long userId,
            @RequestParam Long amount,
            @RequestParam(required = false) String referenceCode,
            @RequestParam(required = false) String description,
            @AuthenticationPrincipal User currentUser
    ) {
        PrincipalAssertions.requireSameUser(currentUser, userId);
        Wallet wallet = walletService.topup(currentUser.getId(), amount, referenceCode, description);
        return ResponseEntity.ok(ApiResponse.ok(wallet, "Nạp tiền thành công"));
    }

    @PostMapping("/{userId}/withdraw")
    @Operation(summary = "Yêu cầu rút tiền thưởng (Tối thiểu 30.000 VNĐ, trả theo lô thứ Sáu)")
    public ResponseEntity<ApiResponse<String>> withdraw(
            @PathVariable Long userId,
            @RequestParam Long amount,
            @RequestParam String bankInfo,
            @AuthenticationPrincipal User currentUser
    ) {
        PrincipalAssertions.requireSameUser(currentUser, userId);
        walletService.requestWithdrawal(currentUser.getId(), amount, bankInfo);
        return ResponseEntity.ok(ApiResponse.ok("Yêu cầu rút " + amount + "đ đã được ghi nhận vào hàng đợi chi trả đợt thứ Sáu.", "WITHDRAWAL_REQUESTED"));
    }
}
