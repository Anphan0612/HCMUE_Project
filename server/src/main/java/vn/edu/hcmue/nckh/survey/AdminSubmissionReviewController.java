package vn.edu.hcmue.nckh.survey;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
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
import vn.edu.hcmue.nckh.survey.dto.ApproveSubmissionRequest;
import vn.edu.hcmue.nckh.survey.dto.RejectSubmissionRequest;
import vn.edu.hcmue.nckh.survey.dto.SurveySubmissionReviewItem;
import vn.edu.hcmue.nckh.user.User;

@RestController
@RequestMapping("/api/admin/submissions")
@Tag(name = "Admin Submission Review", description = "Hàng chờ kiểm duyệt thủ công MANUAL_REVIEW dành cho quản trị viên độc lập (S4-03)")
public class AdminSubmissionReviewController {

    private final SubmissionReviewService reviewService;
    private final ClientIpResolver clientIpResolver;

    public AdminSubmissionReviewController(
            SubmissionReviewService reviewService,
            ClientIpResolver clientIpResolver
    ) {
        this.reviewService = reviewService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping
    @Operation(summary = "Danh sách phản hồi cần kiểm duyệt thủ công (mặc định MANUAL_REVIEW)")
    public ResponseEntity<ApiResponse<PagedResponse<SurveySubmissionReviewItem>>> listSubmissions(
            @RequestParam(required = false) Long surveyId,
            @RequestParam(defaultValue = "MANUAL_REVIEW") String status,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal User currentUser
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                reviewService.listManualReviewSubmissionsForAdmin(currentUser, surveyId, status, search, page, size)
        ));
    }

    @PostMapping("/{submissionId}/approve")
    @Operation(summary = "Admin độc lập duyệt phản hồi MANUAL_REVIEW (bút toán JA)")
    public ResponseEntity<ApiResponse<SurveySubmissionReviewItem>> approveSubmission(
            @PathVariable Long submissionId,
            @RequestBody(required = false) ApproveSubmissionRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        SurveySubmissionReviewItem item = reviewService.approveByAdmin(
                submissionId,
                currentUser,
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                item,
                "Đã duyệt phản hồi kiểm duyệt thủ công và chốt thưởng mô phỏng."
        ));
    }

    @PostMapping("/{submissionId}/reject")
    @Operation(summary = "Admin độc lập từ chối phản hồi MANUAL_REVIEW có lý do (bút toán JR)")
    public ResponseEntity<ApiResponse<SurveySubmissionReviewItem>> rejectSubmission(
            @PathVariable Long submissionId,
            @RequestBody RejectSubmissionRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        SurveySubmissionReviewItem item = reviewService.rejectByAdmin(
                submissionId,
                currentUser,
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                item,
                "Đã từ chối phản hồi kiểm duyệt thủ công và giữ dự phòng khiếu nại 3 ngày làm việc."
        ));
    }
}
