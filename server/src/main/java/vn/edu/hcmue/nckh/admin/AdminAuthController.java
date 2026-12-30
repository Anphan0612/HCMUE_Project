package vn.edu.hcmue.nckh.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.hcmue.nckh.admin.dto.AdminLoginRequest;
import vn.edu.hcmue.nckh.auth.AuthController;
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.auth.ClientIpResolver;
import vn.edu.hcmue.nckh.auth.SessionService;
import vn.edu.hcmue.nckh.auth.dto.AuthResponse;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.user.User;

@RestController
@RequestMapping("/api/admin/auth")
@Tag(name = "Admin Auth", description = "Đăng nhập cổng quản trị riêng (bắt buộc qua MFA/TOTP trước khi có quyền ROLE_ADMIN)")
public class AdminAuthController {

    private final AdminAuthService adminAuthService;
    private final AdminMfaService adminMfaService;
    private final SessionService sessionService;
    private final AuthCookieHelper authCookieHelper;
    private final ClientIpResolver clientIpResolver;

    public AdminAuthController(
            AdminAuthService adminAuthService,
            AdminMfaService adminMfaService,
            SessionService sessionService,
            AuthCookieHelper authCookieHelper,
            ClientIpResolver clientIpResolver
    ) {
        this.adminAuthService = adminAuthService;
        this.adminMfaService = adminMfaService;
        this.sessionService = sessionService;
        this.authCookieHelper = authCookieHelper;
        this.clientIpResolver = clientIpResolver;
    }

    @PostMapping("/login")
    @Operation(summary = "Đăng nhập admin bước 1 (mật khẩu) — phát phiên ROLE_ADMIN_MFA_PENDING")
    public ResponseEntity<ApiResponse<AuthResponse>> login(
            @Valid @RequestBody AdminLoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        String clientIp = clientIpResolver.resolve(httpRequest);
        User admin = adminAuthService.authenticate(request.email(), request.password(), clientIp);

        String priorRawToken = authCookieHelper.extractSessionToken(httpRequest).orElse(null);
        SessionService.IssuedSession issued = sessionService.rotateSession(
                priorRawToken,
                admin,
                clientIp,
                httpRequest.getHeader("User-Agent"),
                false,
                SessionService.REVOKE_REASON_ROTATED_ON_LOGIN
        );
        authCookieHelper.addSessionCookie(httpResponse, issued.rawToken());

        boolean mfaEnrolled = adminMfaService.isEnrolled(admin.getId());
        AuthResponse response = AuthController.toAuthResponse(admin, false, mfaEnrolled);
        String msg = mfaEnrolled
                ? "Vui lòng nhập mã TOTP hoặc mã khôi phục để hoàn tất đăng nhập."
                : "Vui lòng thiết lập xác thực hai yếu tố (MFA/TOTP) để kích hoạt quyền quản trị.";
        return ResponseEntity.ok(ApiResponse.ok(response, msg));
    }
}
