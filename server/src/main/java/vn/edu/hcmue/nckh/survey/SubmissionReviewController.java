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
import vn.edu.hcmue.nckh.auth.ClientIpResolver;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.config.SessionAuthFilter;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.survey.dto.ApproveSubmissionRequest;
import vn.edu.hcmue.nckh.survey.dto.RejectSubmissionRequest;
import vn.edu.hcmue.nckh.survey.dto.StudentSubmissionHistoryResponse;
import vn.edu.hcmue.nckh.survey.dto.SurveySubmissionReviewItem;
import vn.edu.hcmue.nckh.survey.dto.SurveySubmissionsPageResponse;
import vn.edu.hcmue.nckh.user.User;

@RestController
@RequestMapping("/api")
@Tag(name = "Submission Review", description = "Danh sách phản hồi, duyệt/từ chối có lý do và lịch sử sinh viên (S4-03)")
public class SubmissionReviewController {

    private final SubmissionReviewService reviewService;
    private final ClientIpResolver clientIpResolver;

    public SubmissionReviewController(
            SubmissionReviewService reviewService,
            ClientIpResolver clientIpResolver
    ) {
        this.reviewService = reviewService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping("/surveys/{surveyId}/submissions")
    @Operation(summary = "Danh sách phản hồi của khảo sát dành cho chủ sở hữu hoặc quản trị viên đã MFA")
    public ResponseEntity<ApiResponse<SurveySubmissionsPageResponse>> listSurveySubmissions(
            @PathVariable Long surveyId,
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        boolean isVerifiedAdmin = "ADMIN".equalsIgnoreCase(principal.getRole())
                && Boolean.TRUE.equals(httpRequest.getAttribute(SessionAuthFilter.ATTR_MFA_VERIFIED));
        return ResponseEntity.ok(ApiResponse.ok(
                reviewService.listSurveySubmissionsForCreatorOrAdmin(
                        surveyId, principal, isVerifiedAdmin, status, search, page, size
                )
        ));
    }

    @PostMapping("/surveys/{surveyId}/submissions/{submissionId}/approve")
    @Operation(summary = "Chủ khảo sát duyệt phản hồi PENDING và chốt bút toán JA nguyên tử")
    public ResponseEntity<ApiResponse<SurveySubmissionReviewItem>> approveByCreator(
            @PathVariable Long surveyId,
            @PathVariable Long submissionId,
            @RequestBody(required = false) ApproveSubmissionRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        SurveySubmissionReviewItem item = reviewService.approveByCreator(
                surveyId,
                submissionId,
                principal.getId(),
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                item,
                "Đã duyệt phản hồi và chuyển thưởng sang số dư khả dụng (mô phỏng)."
        ));
    }

    @PostMapping("/surveys/{surveyId}/submissions/{submissionId}/reject")
    @Operation(summary = "Chủ khảo sát từ chối phản hồi PENDING có lý do và giữ dự phòng khiếu nại 3 ngày làm việc (JR)")
    public ResponseEntity<ApiResponse<SurveySubmissionReviewItem>> rejectByCreator(
            @PathVariable Long surveyId,
            @PathVariable Long submissionId,
            @RequestBody RejectSubmissionRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        SurveySubmissionReviewItem item = reviewService.rejectByCreator(
                surveyId,
                submissionId,
                principal.getId(),
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                item,
                "Đã từ chối phản hồi có lý do. Khoản ngân sách được giữ trong dự phòng khiếu nại 3 ngày làm việc (không ghi thưởng, không thu phí)."
        ));
    }

    @GetMapping("/submissions/me")
    @Operation(summary = "Lịch sử phản hồi và phân tách số dư ví khả dụng/chờ duyệt của sinh viên hiện tại")
    public ResponseEntity<ApiResponse<StudentSubmissionHistoryResponse>> listMySubmissions(
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal User currentUser
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        return ResponseEntity.ok(ApiResponse.ok(
                reviewService.listMySubmissions(principal.getId(), status, page, size)
        ));
    }
}
