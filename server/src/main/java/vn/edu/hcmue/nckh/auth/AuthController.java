package vn.edu.hcmue.nckh.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.hcmue.nckh.auth.dto.AuthResponse;
import vn.edu.hcmue.nckh.auth.dto.SendOtpRequest;
import vn.edu.hcmue.nckh.auth.dto.VerifyOtpRequest;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.trust.TrustEngineService;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserService;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication", description = "Xác thực danh tính sinh viên qua mã OTP Outlook & JWT")
public class AuthController {

    private final OtpService otpService;
    private final UserService userService;
    private final JwtService jwtService;
    private final TrustEngineService trustEngineService;

    public AuthController(
            OtpService otpService,
            UserService userService,
            JwtService jwtService,
            TrustEngineService trustEngineService
    ) {
        this.otpService = otpService;
        this.userService = userService;
        this.jwtService = jwtService;
        this.trustEngineService = trustEngineService;
    }

    @PostMapping("/send-otp")
    @Operation(summary = "Gửi mã OTP 6 số vào hộp thư Outlook sinh viên", description = "Kiểm tra email @student.hcmue.edu.vn, bóc tách MSSV và gửi mã OTP có hiệu lực 5 phút.")
    public ResponseEntity<ApiResponse<String>> sendOtp(@Valid @RequestBody SendOtpRequest request) {
        otpService.generateAndSendOtp(request.email());
        return ResponseEntity.ok(ApiResponse.ok("Mã xác thực OTP đã được gửi đến hộp thư Outlook của bạn.", "OTP_SENT"));
    }

    @PostMapping("/verify-otp")
    @Operation(summary = "Xác thực mã OTP và cấp JWT Token", description = "So khớp mã OTP. Nếu đúng, cấp quyền Cấp 1 (hoặc Cấp 2 nếu trong Whitelist Khoa).")
    public ResponseEntity<ApiResponse<AuthResponse>> verifyOtp(@Valid @RequestBody VerifyOtpRequest request) {
        // 1. Xác thực OTP
        otpService.verifyOtp(request.email(), request.otpCode());

        // 2. Tạo hoặc lấy thông tin người dùng
        User user = userService.getOrCreateStudentUser(request.email(), request.fullName());

        // 3. Đánh giá phân cấp tin cậy
        TrustEngineService.TrustEvaluationResult eval = trustEngineService.evaluate(user, null);
        if (user.getTrustLevel() < eval.level().getLevel()) {
            user = userService.updateTrustLevel(user.getId(), eval.level().getLevel());
        }

        // 4. Tạo JWT token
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
                eval.level().getDescription()
        );

        return ResponseEntity.ok(ApiResponse.ok(authResponse, "Xác thực thành công. Chào mừng bạn đến với HCMUE NCKH."));
    }

    @GetMapping("/me")
    @Operation(summary = "Lấy thông tin tài khoản hiện tại từ JWT token")
    public ResponseEntity<ApiResponse<AuthResponse>> getProfile(@AuthenticationPrincipal User currentUser) {
        if (currentUser == null) {
            return ResponseEntity.status(401).body(ApiResponse.error("Chưa đăng nhập", "UNAUTHORIZED"));
        }

        TrustEngineService.TrustEvaluationResult eval = trustEngineService.evaluate(currentUser, null);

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
                eval.level().getDescription()
        );
        return ResponseEntity.ok(ApiResponse.ok(res));
    }
}
