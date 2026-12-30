package vn.edu.hcmue.nckh.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import vn.edu.hcmue.nckh.admin.AdminMfaService;
import vn.edu.hcmue.nckh.auth.dto.AuthResponse;
import vn.edu.hcmue.nckh.auth.dto.SendOtpRequest;
import vn.edu.hcmue.nckh.auth.dto.SendOtpResponse;
import vn.edu.hcmue.nckh.auth.dto.VerifyOtpRequest;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.config.SessionAuthFilter;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserService;

import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication", description = "Xác thực quyền truy cập hộp thư sinh viên qua OTP và phiên HttpOnly Cookie")
public class AuthController {

    private static final String VERIFIED_MAILBOX_DESCRIPTION =
            "Đã xác thực quyền truy cập hộp thư @student.hcmue.edu.vn";
    private static final String ADMIN_TRUST_DESCRIPTION =
            "Tài khoản quản trị viên hệ thống (bắt buộc MFA/TOTP)";

    private final OtpService otpService;
    private final UserService userService;
    private final SessionService sessionService;
    private final AuthCookieHelper authCookieHelper;
    private final ClientIpResolver clientIpResolver;
    private final AdminMfaService adminMfaService;

    public AuthController(
            OtpService otpService,
            UserService userService,
            SessionService sessionService,
            AuthCookieHelper authCookieHelper,
            ClientIpResolver clientIpResolver,
            AdminMfaService adminMfaService
    ) {
        this.otpService = otpService;
        this.userService = userService;
        this.sessionService = sessionService;
        this.authCookieHelper = authCookieHelper;
        this.clientIpResolver = clientIpResolver;
        this.adminMfaService = adminMfaService;
    }

    @GetMapping("/csrf")
    @Operation(
            summary = "Khởi tạo token CSRF cho SPA",
            description = "Phát cookie XSRF-TOKEN (SameSite=Lax) và trả về tên header/giá trị token để gửi kèm các request thay đổi trạng thái."
    )
    public ResponseEntity<ApiResponse<Map<String, String>>> getCsrfToken(CsrfToken csrfToken) {
        // Accessing getToken() forces Spring Security 6 deferred CsrfToken to emit Set-Cookie: XSRF-TOKEN
        String tokenValue = csrfToken.getToken();
        return ResponseEntity.ok(ApiResponse.ok(Map.of(
                "headerName", csrfToken.getHeaderName(),
                "token", tokenValue
        )));
    }

    @PostMapping("/send-otp")
    @Operation(
            summary = "Gửi mã OTP 6 số vào hộp thư sinh viên",
            description = "Kiểm tra miền @student.hcmue.edu.vn, áp dụng rate limit phân tầng, vô hiệu hóa mã cũ và gửi mã OTP có hiệu lực 5 phút."
    )
    public ResponseEntity<ApiResponse<SendOtpResponse>> sendOtp(
            @Valid @RequestBody SendOtpRequest request,
            HttpServletRequest httpRequest
    ) {
        String clientIp = clientIpResolver.resolve(httpRequest);
        String normalizedEmail = otpService.generateAndSendOtp(request.email(), clientIp);
        SendOtpResponse response = new SendOtpResponse(
                normalizedEmail,
                otpService.getExpirationSeconds(),
                otpService.getResendCooldownSeconds()
        );
        return ResponseEntity.ok(ApiResponse.ok(response, "Mã xác thực OTP đã được gửi đến hộp thư sinh viên của bạn."));
    }

    @PostMapping("/verify-otp")
    @Operation(
            summary = "Xác thực mã OTP và thiết lập phiên đăng nhập HttpOnly cookie",
            description = "Tiêu thụ mã OTP một lần nguyên tử, từ chối tài khoản đang khóa và cấp cookie phiên HCMUE_SESSION (không trả token qua JSON)."
    )
    public ResponseEntity<ApiResponse<AuthResponse>> verifyOtp(
            @Valid @RequestBody VerifyOtpRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        String clientIp = clientIpResolver.resolve(httpRequest);
        String normalizedEmail = otpService.verifyOtp(request.email(), request.otpCode(), clientIp);

        Optional<User> existingOpt = userService.findByEmail(normalizedEmail);
        if (existingOpt.isPresent() && "ADMIN".equalsIgnoreCase(existingOpt.get().getRole())) {
            throw new BusinessException(
                    "Tài khoản quản trị viên phải đăng nhập qua cổng quản trị và xác thực MFA/TOTP.",
                    HttpStatus.FORBIDDEN,
                    "ADMIN_LOGIN_REQUIRED"
            );
        }

        User user = existingOpt.orElseGet(() -> userService.getOrCreateStudentUser(normalizedEmail, request.fullName()));

        if (!user.isAccountActive()) {
            authCookieHelper.clearSessionCookie(httpResponse);
            throw new BusinessException(
                    "Tài khoản hiện đang tạm khóa. Vui lòng liên hệ quản trị viên.",
                    HttpStatus.FORBIDDEN,
                    "ACCOUNT_LOCKED"
            );
        }

        // Session fixation defense: atomically revoke any pre-existing session cookie and issue a new one
        String priorRawToken = authCookieHelper.extractSessionToken(httpRequest).orElse(null);
        SessionService.IssuedSession issued = sessionService.rotateSession(
                priorRawToken,
                user,
                clientIp,
                httpRequest.getHeader("User-Agent"),
                false,
                SessionService.REVOKE_REASON_ROTATED_ON_LOGIN
        );
        authCookieHelper.addSessionCookie(httpResponse, issued.rawToken());

        AuthResponse authResponse = toAuthResponse(user, false, false);

        return ResponseEntity.ok(ApiResponse.ok(authResponse, "Xác thực OTP thành công."));
    }

    @PostMapping("/logout")
    @Operation(
            summary = "Đăng xuất và thu hồi phiên đăng nhập tức thì",
            description = "Đánh dấu phiên hiện tại đã thu hồi trong PostgreSQL và xóa cookie HCMUE_SESSION trên trình duyệt."
    )
    public ResponseEntity<ApiResponse<Map<String, Boolean>>> logout(
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        authCookieHelper.extractSessionToken(httpRequest)
                .ifPresent(token -> sessionService.revokeByRawToken(token, SessionService.REVOKE_REASON_LOGOUT));
        authCookieHelper.clearSessionCookie(httpResponse);
        return ResponseEntity.ok(ApiResponse.ok(Map.of("loggedOut", true), "Đã đăng xuất khỏi phiên hiện tại."));
    }

    @GetMapping("/me")
    @Operation(summary = "Lấy thông tin phiên đăng nhập hiện tại từ HttpOnly cookie")
    public ResponseEntity<ApiResponse<AuthResponse>> getProfile(
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        boolean isAdmin = "ADMIN".equalsIgnoreCase(principal.getRole());
        boolean mfaVerified = isAdmin && Boolean.TRUE.equals(httpRequest.getAttribute(SessionAuthFilter.ATTR_MFA_VERIFIED));
        boolean mfaEnrolled = isAdmin && adminMfaService.isEnrolled(principal.getId());
        return ResponseEntity.ok(ApiResponse.ok(toAuthResponse(principal, mfaVerified, mfaEnrolled)));
    }

    public static AuthResponse toAuthResponse(User user, boolean mfaVerified, boolean mfaEnrolled) {
        String trustDescription = "ADMIN".equalsIgnoreCase(user.getRole())
                ? ADMIN_TRUST_DESCRIPTION
                : VERIFIED_MAILBOX_DESCRIPTION;
        return new AuthResponse(
                null,
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getMssv(),
                user.getBatch(),
                user.getAcademicYear(),
                user.getFacultyName(),
                user.getRole(),
                user.getTrustLevel(),
                trustDescription,
                user.getMajorName(),
                user.getAdvisorName(),
                user.isProfileSelfDeclared(),
                mfaVerified,
                mfaEnrolled
        );
    }
}
