package vn.edu.hcmue.nckh.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.hcmue.nckh.admin.dto.AdminMfaCodeRequest;
import vn.edu.hcmue.nckh.admin.dto.AdminMfaConfirmResponse;
import vn.edu.hcmue.nckh.admin.dto.AdminMfaRecoverResponse;
import vn.edu.hcmue.nckh.admin.dto.AdminMfaSetupResponse;
import vn.edu.hcmue.nckh.auth.AuthController;
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.auth.ClientIpResolver;
import vn.edu.hcmue.nckh.auth.SessionService;
import vn.edu.hcmue.nckh.auth.dto.AuthResponse;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.user.User;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/mfa")
@Tag(name = "Admin MFA", description = "Thiết lập, xác minh TOTP (RFC 6238) và khôi phục an toàn cho quản trị viên")
public class AdminMfaController {

    private final AdminMfaService adminMfaService;
    private final SessionService sessionService;
    private final AuthCookieHelper authCookieHelper;
    private final ClientIpResolver clientIpResolver;

    public AdminMfaController(
            AdminMfaService adminMfaService,
            SessionService sessionService,
            AuthCookieHelper authCookieHelper,
            ClientIpResolver clientIpResolver
    ) {
        this.adminMfaService = adminMfaService;
        this.sessionService = sessionService;
        this.authCookieHelper = authCookieHelper;
        this.clientIpResolver = clientIpResolver;
    }

    @PostMapping("/setup")
    @Operation(summary = "Khởi tạo khóa TOTP Base32 cho tài khoản admin chưa kích hoạt MFA")
    public ResponseEntity<ApiResponse<AdminMfaSetupResponse>> setup(
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        AdminMfaSetupResponse response = adminMfaService.beginSetup(currentUser, clientIpResolver.resolve(httpRequest));
        return ResponseEntity.ok(ApiResponse.ok(response, "Đã tạo khóa TOTP. Quét hoặc nhập thủ công vào ứng dụng xác thực và xác nhận mã 6 số."));
    }

    @PostMapping("/confirm")
    @Operation(summary = "Xác nhận mã TOTP lần đầu, kích hoạt MFA, phát 8 mã khôi phục một lần và xoay phiên sang ROLE_ADMIN")
    public ResponseEntity<ApiResponse<AdminMfaConfirmResponse>> confirm(
            @Valid @RequestBody AdminMfaCodeRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        String clientIp = clientIpResolver.resolve(httpRequest);
        List<String> recoveryCodes = adminMfaService.confirmEnrollment(currentUser, request.code(), clientIp);
        rotateToMfaVerifiedSession(currentUser, clientIp, httpRequest, httpResponse);
        AuthResponse userDto = AuthController.toAuthResponse(currentUser, true, true);
        return ResponseEntity.ok(ApiResponse.ok(
                new AdminMfaConfirmResponse(userDto, recoveryCodes),
                "Đã kích hoạt MFA/TOTP thành công. Vui lòng lưu lại 8 mã khôi phục (chỉ hiển thị một lần)."
        ));
    }

    @PostMapping("/verify")
    @Operation(summary = "Xác minh mã TOTP bước 2 và xoay phiên sang ROLE_ADMIN")
    public ResponseEntity<ApiResponse<AuthResponse>> verify(
            @Valid @RequestBody AdminMfaCodeRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        String clientIp = clientIpResolver.resolve(httpRequest);
        adminMfaService.verifyTotp(currentUser, request.code(), clientIp);
        rotateToMfaVerifiedSession(currentUser, clientIp, httpRequest, httpResponse);
        return ResponseEntity.ok(ApiResponse.ok(
                AuthController.toAuthResponse(currentUser, true, true),
                "Xác thực MFA thành công."
        ));
    }

    @PostMapping("/recover")
    @Operation(summary = "Dùng một mã khôi phục dùng một lần thay cho TOTP và xoay phiên sang ROLE_ADMIN")
    public ResponseEntity<ApiResponse<AdminMfaRecoverResponse>> recover(
            @Valid @RequestBody AdminMfaCodeRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        String clientIp = clientIpResolver.resolve(httpRequest);
        int remaining = adminMfaService.consumeRecoveryCode(currentUser, request.code(), clientIp);
        rotateToMfaVerifiedSession(currentUser, clientIp, httpRequest, httpResponse);
        return ResponseEntity.ok(ApiResponse.ok(
                new AdminMfaRecoverResponse(AuthController.toAuthResponse(currentUser, true, true), remaining),
                "Đã xác thực bằng mã khôi phục."
        ));
    }

    @PostMapping("/recovery-codes/regenerate")
    @Operation(summary = "Tạo lại 8 mã khôi phục mới (yêu cầu ROLE_ADMIN đã qua MFA và mã TOTP mới)")
    public ResponseEntity<ApiResponse<Map<String, List<String>>>> regenerate(
            @Valid @RequestBody AdminMfaCodeRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        List<String> codes = adminMfaService.regenerateRecoveryCodes(
                currentUser,
                request.code(),
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                Map.of("recoveryCodes", codes),
                "Đã tạo bộ 8 mã khôi phục mới. Toàn bộ mã cũ đã bị vô hiệu hóa."
        ));
    }

    private void rotateToMfaVerifiedSession(
            User admin,
            String clientIp,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        authCookieHelper.extractSessionToken(httpRequest)
                .ifPresent(prior -> sessionService.revokeByRawToken(prior, SessionService.REVOKE_REASON_ROTATED_ON_MFA));
        SessionService.IssuedSession issued = sessionService.createSession(
                admin,
                clientIp,
                httpRequest.getHeader("User-Agent"),
                true
        );
        authCookieHelper.addSessionCookie(httpResponse, issued.rawToken());
    }
}
