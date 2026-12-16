package vn.edu.hcmue.nckh.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.user.dto.StudentProfileResponse;
import vn.edu.hcmue.nckh.user.dto.UpdateStudentProfileRequest;

@RestController
@RequestMapping("/api/users/me")
@Tag(name = "Student Profile", description = "Hồ sơ sinh viên tự khai gắn với tài khoản đang đăng nhập")
public class UserProfileController {

    private final UserService userService;

    public UserProfileController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/profile")
    @Operation(summary = "Lấy hồ sơ tự khai của người dùng đang đăng nhập")
    public ResponseEntity<ApiResponse<StudentProfileResponse>> getMyProfile(
            @AuthenticationPrincipal User currentUser
    ) {
        User user = userService.getAuthenticatedProfile(currentUser);
        return ResponseEntity.ok(ApiResponse.ok(StudentProfileResponse.from(user)));
    }

    @PutMapping("/profile")
    @Operation(summary = "Cập nhật hồ sơ tự khai (họ tên, mã SV, ngành, khoa, năm học, giảng viên hướng dẫn)")
    public ResponseEntity<ApiResponse<StudentProfileResponse>> updateMyProfile(
            @AuthenticationPrincipal User currentUser,
            @Valid @RequestBody UpdateStudentProfileRequest request
    ) {
        User updated = userService.updateSelfDeclaredProfile(currentUser, request);
        return ResponseEntity.ok(ApiResponse.ok(
                StudentProfileResponse.from(updated),
                "Đã lưu thông tin hồ sơ tự khai."
        ));
    }
}
