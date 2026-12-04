package vn.edu.hcmue.nckh.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.hcmue.nckh.auth.dto.AuthResponse;
import vn.edu.hcmue.nckh.auth.dto.SendOtpRequest;
import vn.edu.hcmue.nckh.auth.dto.SendOtpResponse;
import vn.edu.hcmue.nckh.auth.dto.VerifyOtpRequest;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserService;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication", description = "Xác thực quyền truy cập hộp thư sinh viên qua OTP và JWT")
public class AuthController {

    private static final String VERIFIED_MAILBOX_DESCRIPTION =
            "Đã xác thực quyền truy cập hộp thư @student.hcmue.edu.vn";

    private final OtpService otpService;
    private final UserService userService;
    private final JwtService jwtService;

    public AuthController(
            OtpService otpService,
            UserService userService,
            JwtService jwtService
    ) {
        this.otpService = otpService;
        this.userService = userService;
        this.jwtService = jwtService;
    }

    @PostMapping("/send-otp")
    @Operation(
            summary = "Gửi mã OTP 6 số vào hộp thư sinh viên",
            description = "Kiểm tra miền @student.hcmue.edu.vn, vô hiệu hóa mã cũ và gửi mã OTP có hiệu lực 5 phút."
    )
    public ResponseEntity<ApiResponse<SendOtpResponse>> sendOtp(@Valid @RequestBody SendOtpRequest request) {
        String normalizedEmail = otpService.generateAndSendOtp(request.email());
        SendOtpResponse response = new SendOtpResponse(normalizedEmail, otpService.getExpirationSeconds());
        return ResponseEntity.ok(ApiResponse.ok(response, "Mã xác thực OTP đã được gửi đến hộp thư sinh viên của bạn."));
    }

    @PostMapping("/verify-otp")
    @Operation(
            summary = "Xác thực mã OTP và cấp JWT phiên đăng nhập",
            description = "Tiêu thụ mã OTP một lần nguyên tử và trả về phiên đăng nhập. Không tự suy đoán MSSV/khoa từ email."
    )
    public ResponseEntity<ApiResponse<AuthResponse>> verifyOtp(@Valid @RequestBody VerifyOtpRequest request) {
        String normalizedEmail = otpService.verifyOtp(request.email(), request.otpCode());
        User user = userService.getOrCreateStudentUser(normalizedEmail, request.fullName());
        String token = jwtService.generateToken(user);

        AuthResponse authResponse = new AuthResponse(
                token,
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getMssv(),
                user.getBatch(),
                user.getAcademicYear(),
                user.getFacultyName(),
                user.getRole(),
                user.getTrustLevel(),
                VERIFIED_MAILBOX_DESCRIPTION
        );

        return ResponseEntity.ok(ApiResponse.ok(authResponse, "Xác thực OTP thành công."));
    }

    @GetMapping("/me")
    @Operation(summary = "Lấy thông tin phiên đăng nhập hiện tại từ JWT token")
    public ResponseEntity<ApiResponse<AuthResponse>> getProfile(@AuthenticationPrincipal User currentUser) {
        if (currentUser == null) {
            return ResponseEntity.status(401).body(ApiResponse.error("Chưa đăng nhập", "UNAUTHORIZED"));
        }

        AuthResponse res = new AuthResponse(
                null,
                currentUser.getId(),
                currentUser.getEmail(),
                currentUser.getFullName(),
                currentUser.getMssv(),
                currentUser.getBatch(),
                currentUser.getAcademicYear(),
                currentUser.getFacultyName(),
                currentUser.getRole(),
                currentUser.getTrustLevel(),
                VERIFIED_MAILBOX_DESCRIPTION
        );
        return ResponseEntity.ok(ApiResponse.ok(res));
    }
}
