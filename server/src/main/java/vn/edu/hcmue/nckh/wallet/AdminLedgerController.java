package vn.edu.hcmue.nckh.wallet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.hcmue.nckh.admin.dto.PagedResponse;
import vn.edu.hcmue.nckh.auth.ClientIpResolver;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.wallet.dto.AdminTestCreditRequest;
import vn.edu.hcmue.nckh.wallet.dto.LedgerJournalResponse;
import vn.edu.hcmue.nckh.wallet.dto.LedgerReconciliationResponse;
import vn.edu.hcmue.nckh.wallet.dto.ReverseJournalRequest;

@RestController
@RequestMapping("/api/admin")
@Tag(name = "Admin Ledger & Test Wallet", description = "Cấp số dư thử nghiệm có audit và tra cứu/đảo bút toán sổ cái bất biến (chỉ ROLE_ADMIN đã qua MFA)")
public class AdminLedgerController {

    private final LedgerService ledgerService;
    private final ClientIpResolver clientIpResolver;

    public AdminLedgerController(LedgerService ledgerService, ClientIpResolver clientIpResolver) {
        this.ledgerService = ledgerService;
        this.clientIpResolver = clientIpResolver;
    }

    @PostMapping("/wallet/test-credit")
    @Operation(summary = "Cấp số dư thử nghiệm (chỉ chế độ SIMULATED, có idempotency và audit log)")
    public ResponseEntity<ApiResponse<LedgerJournalResponse>> grantTestCredit(
            @Valid @RequestBody AdminTestCreditRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        LedgerJournalResponse journal = ledgerService.grantTestCredit(
                currentUser,
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                journal,
                "Đã cấp số dư thử nghiệm (MÔ PHỎNG) và ghi nhận bút toán sổ cái bất biến."
        ));
    }

    @GetMapping("/ledger/reconciliation")
    @Operation(summary = "Đối soát tổng bút toán kép toàn cục với số dư ví và khoản tạm giữ (chỉ đọc)")
    public ResponseEntity<ApiResponse<LedgerReconciliationResponse>> getReconciliation(
            @AuthenticationPrincipal User currentUser
    ) {
        PrincipalAssertions.requireAdmin(currentUser);
        return ResponseEntity.ok(ApiResponse.ok(ledgerService.reconcileSimulatedLedger()));
    }

    @GetMapping("/ledger/journals")
    @Operation(summary = "Tra cứu nhật ký bút toán kép bất biến (phân trang)")
    public ResponseEntity<ApiResponse<PagedResponse<LedgerJournalResponse>>> listJournals(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) String referenceCode,
            @AuthenticationPrincipal User currentUser
    ) {
        PrincipalAssertions.requireAdmin(currentUser);
        return ResponseEntity.ok(ApiResponse.ok(
                ledgerService.listJournals(page, size, userId, eventType, referenceCode)
        ));
    }

    @PostMapping("/ledger/journals/{journalId}/reverse")
    @Operation(summary = "Sửa sai bằng bút toán bù đảo chiều (không sửa/xóa dòng gốc)")
    public ResponseEntity<ApiResponse<LedgerJournalResponse>> reverseJournal(
            @PathVariable Long journalId,
            @Valid @RequestBody ReverseJournalRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        LedgerJournalResponse reversal = ledgerService.reverseJournal(
                currentUser,
                journalId,
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                reversal,
                "Đã ghi nhận bút toán bù thành công. Bút toán gốc vẫn được giữ nguyên bất biến."
        ));
    }
}
