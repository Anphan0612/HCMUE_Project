package vn.edu.hcmue.nckh.survey;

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
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.survey.dto.AdminSurveyModerationResponse;
import vn.edu.hcmue.nckh.survey.dto.ApproveSurveyRequest;
import vn.edu.hcmue.nckh.survey.dto.RejectSurveyRequest;
import vn.edu.hcmue.nckh.user.User;

@RestController
@RequestMapping("/api/admin/surveys")
@Tag(name = "Admin Survey Moderation", description = "Kiểm duyệt khảo sát, tạm giữ ngân sách nguyên tử và audit (S3-04)")
public class AdminSurveyModerationController {

    private final AdminSurveyModerationService moderationService;
    private final ClientIpResolver clientIpResolver;

    public AdminSurveyModerationController(
            AdminSurveyModerationService moderationService,
            ClientIpResolver clientIpResolver
    ) {
        this.moderationService = moderationService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping
    @Operation(summary = "Hàng chờ kiểm duyệt khảo sát (mặc định PENDING_APPROVAL)")
    public ResponseEntity<ApiResponse<PagedResponse<AdminSurveyModerationResponse>>> listSurveys(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "PENDING_APPROVAL") String status,
            @RequestParam(required = false) String search,
            @AuthenticationPrincipal User currentUser
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                moderationService.listSurveys(currentUser, page, size, status, search)
        ));
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Duyệt khảo sát, tạm giữ ngân sách và chuyển ACTIVE nguyên tử")
    public ResponseEntity<ApiResponse<AdminSurveyModerationResponse>> approveSurvey(
            @PathVariable Long id,
            @Valid @RequestBody ApproveSurveyRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        AdminSurveyModerationResponse result = moderationService.approveSurvey(
                currentUser,
                id,
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                result,
                "Đã phê duyệt khảo sát, tạm giữ ngân sách an toàn và chuyển sang ACTIVE."
        ));
    }

    @PostMapping("/{id}/reject")
    @Operation(summary = "Từ chối khảo sát có lý do bắt buộc (không chạm ví)")
    public ResponseEntity<ApiResponse<AdminSurveyModerationResponse>> rejectSurvey(
            @PathVariable Long id,
            @Valid @RequestBody RejectSurveyRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        AdminSurveyModerationResponse result = moderationService.rejectSurvey(
                currentUser,
                id,
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                result,
                "Đã từ chối khảo sát và lưu lý do phản hồi."
        ));
    }
}
