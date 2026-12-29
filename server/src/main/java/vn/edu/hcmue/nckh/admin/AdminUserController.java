package vn.edu.hcmue.nckh.admin;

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
import vn.edu.hcmue.nckh.admin.dto.AdminAccountActionRequest;
import vn.edu.hcmue.nckh.admin.dto.AdminUserSummaryResponse;
import vn.edu.hcmue.nckh.admin.dto.AuditLogResponse;
import vn.edu.hcmue.nckh.admin.dto.PagedResponse;
import vn.edu.hcmue.nckh.auth.ClientIpResolver;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.user.User;

@RestController
@RequestMapping("/api/admin")
@Tag(name = "Admin Governance", description = "Quản lý tài khoản người dùng, khóa/mở khóa thu hồi phiên và nhật ký kiểm toán")
public class AdminUserController {

    private final AdminUserService adminUserService;
    private final AuditLogService auditLogService;
    private final ClientIpResolver clientIpResolver;

    public AdminUserController(
            AdminUserService adminUserService,
            AuditLogService auditLogService,
            ClientIpResolver clientIpResolver
    ) {
        this.adminUserService = adminUserService;
        this.auditLogService = auditLogService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping("/users")
    @Operation(summary = "Danh sách người dùng có phân trang và bộ lọc (chỉ ROLE_ADMIN đã qua MFA)")
    public ResponseEntity<ApiResponse<PagedResponse<AdminUserSummaryResponse>>> listUsers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String status
    ) {
        return ResponseEntity.ok(ApiResponse.ok(adminUserService.listUsers(page, size, search, role, status)));
    }

    @PostMapping("/users/{userId}/lock")
    @Operation(summary = "Khóa tài khoản người dùng, thu hồi mọi phiên tức thì và ghi audit log")
    public ResponseEntity<ApiResponse<AdminUserSummaryResponse>> lockUser(
            @PathVariable Long userId,
            @Valid @RequestBody AdminAccountActionRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        AdminUserSummaryResponse locked = adminUserService.lockUser(
                currentUser,
                userId,
                request.reason(),
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(locked, "Đã khóa tài khoản và thu hồi toàn bộ phiên đăng nhập."));
    }

    @PostMapping("/users/{userId}/unlock")
    @Operation(summary = "Mở khóa tài khoản người dùng và ghi audit log")
    public ResponseEntity<ApiResponse<AdminUserSummaryResponse>> unlockUser(
            @PathVariable Long userId,
            @Valid @RequestBody AdminAccountActionRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        AdminUserSummaryResponse unlocked = adminUserService.unlockUser(
                currentUser,
                userId,
                request.reason(),
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(unlocked, "Đã mở khóa tài khoản."));
    }

    @GetMapping("/audit-logs")
    @Operation(summary = "Xem nhật ký kiểm toán bảo mật bất biến (chỉ ROLE_ADMIN đã qua MFA)")
    public ResponseEntity<ApiResponse<PagedResponse<AuditLogResponse>>> listAuditLogs(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Long targetUserId,
            @RequestParam(required = false) String action
    ) {
        return ResponseEntity.ok(ApiResponse.ok(auditLogService.listAuditLogs(page, size, targetUserId, action)));
    }
}
