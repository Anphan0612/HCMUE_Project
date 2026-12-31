package vn.edu.hcmue.nckh.survey;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.hcmue.nckh.auth.ClientIpResolver;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.config.SessionAuthFilter;
import vn.edu.hcmue.nckh.survey.dto.CreateSurveyRequest;
import vn.edu.hcmue.nckh.survey.dto.SubmitSurveyForApprovalRequest;
import vn.edu.hcmue.nckh.survey.dto.SurveyResponse;
import vn.edu.hcmue.nckh.user.User;

import java.util.List;

@RestController
@RequestMapping("/api/surveys")
@Tag(name = "Surveys", description = "Sàn giao dịch khảo sát hai phía (Người đăng NCKH & Sinh viên làm bài)")
public class SurveyController {

    private final SurveyService surveyService;
    private final ClientIpResolver clientIpResolver;

    public SurveyController(SurveyService surveyService, ClientIpResolver clientIpResolver) {
        this.surveyService = surveyService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping
    @Operation(summary = "Lấy danh sách các khảo sát đang mở cho sinh viên làm")
    public ResponseEntity<ApiResponse<List<SurveyResponse>>> getActiveSurveys(
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        boolean verifiedAdmin = isVerifiedAdmin(principal, httpRequest);
        List<SurveyResponse> responses = surveyService.getActiveSurveys().stream()
                .map(s -> SurveyResponse.from(
                        s,
                        verifiedAdmin || (s.getCreatorId() != null && s.getCreatorId().equals(principal.getId()))
                ))
                .toList();
        return ResponseEntity.ok(ApiResponse.ok(responses));
    }

    @GetMapping("/mine")
    @Operation(summary = "Lấy danh sách toàn bộ khảo sát của chính người đăng (nháp, chờ duyệt, đang mở, đã hủy)")
    public ResponseEntity<ApiResponse<List<SurveyResponse>>> getMySurveys(
            @AuthenticationPrincipal User currentUser
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        List<SurveyResponse> responses = surveyService.getSurveysByCreator(principal.getId()).stream()
                .map(s -> SurveyResponse.from(s, true))
                .toList();
        return ResponseEntity.ok(ApiResponse.ok(responses));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Xem chi tiết một khảo sát")
    public ResponseEntity<ApiResponse<SurveyResponse>> getSurveyById(
            @PathVariable Long id,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        Survey survey = surveyService.getById(id);
        boolean verifiedAdmin = isVerifiedAdmin(principal, httpRequest);
        boolean isCreator = survey.getCreatorId() != null && survey.getCreatorId().equals(principal.getId());
        if (!"ACTIVE".equalsIgnoreCase(survey.getStatus()) && !isCreator && !verifiedAdmin) {
            throw new BusinessException(
                    "Bạn không có quyền xem khảo sát này.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }
        return ResponseEntity.ok(ApiResponse.ok(SurveyResponse.from(survey, isCreator || verifiedAdmin)));
    }

    @PostMapping
    @Operation(summary = "Nhóm NCKH tạo bản nháp khảo sát mới (chưa công khai và chưa tạm giữ ngân sách)")
    public ResponseEntity<ApiResponse<SurveyResponse>> createSurvey(
            @RequestParam(required = false) Long creatorId,
            @Valid @RequestBody CreateSurveyRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        if (creatorId != null) {
            PrincipalAssertions.requireSameUser(principal, creatorId);
        }
        Survey survey = surveyService.createSurvey(
                principal.getId(),
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                SurveyResponse.from(survey, true),
                "Đã lưu bản nháp khảo sát (chưa công khai và chưa tạm giữ ngân sách)."
        ));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Chỉnh sửa bản nháp khảo sát (chỉ chủ sở hữu, chỉ khi DRAFT)")
    public ResponseEntity<ApiResponse<SurveyResponse>> updateDraft(
            @PathVariable Long id,
            @Valid @RequestBody CreateSurveyRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        Survey survey = surveyService.updateDraft(
                id,
                principal.getId(),
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                SurveyResponse.from(survey, true),
                "Đã cập nhật bản nháp và báo giá mới nhất."
        ));
    }

    @PostMapping("/{id}/submit-for-approval")
    @Operation(summary = "Xác nhận báo giá cần tạm giữ và gửi khảo sát cho quản trị viên duyệt")
    public ResponseEntity<ApiResponse<SurveyResponse>> submitForApproval(
            @PathVariable Long id,
            @Valid @RequestBody SubmitSurveyForApprovalRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        Survey survey = surveyService.submitForApproval(
                id,
                principal.getId(),
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                SurveyResponse.from(survey, true),
                "Đã gửi khảo sát chờ duyệt. Ngân sách sẽ chỉ được tạm giữ khi quản trị viên phê duyệt."
        ));
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Chủ sở hữu hủy bản nháp hoặc khảo sát đang chờ duyệt")
    public ResponseEntity<ApiResponse<SurveyResponse>> cancelSurvey(
            @PathVariable Long id,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        Survey survey = surveyService.cancelSurvey(
                id,
                principal.getId(),
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                SurveyResponse.from(survey, true),
                "Đã hủy khảo sát."
        ));
    }

    private static boolean isVerifiedAdmin(User principal, HttpServletRequest httpRequest) {
        return "ADMIN".equalsIgnoreCase(principal.getRole())
                && Boolean.TRUE.equals(httpRequest.getAttribute(SessionAuthFilter.ATTR_MFA_VERIFIED));
    }

    @PostMapping("/{id}/submit")
    @Operation(summary = "Sinh viên nộp mã xác nhận hoàn thành để nhận thưởng")
    public ResponseEntity<ApiResponse<String>> submitSurvey(
            @PathVariable Long id,
            @RequestParam Long studentId,
            @RequestParam String completionCode,
            @RequestParam int durationSeconds,
            @AuthenticationPrincipal User currentUser
    ) {
        PrincipalAssertions.requireSameUser(currentUser, studentId);
        surveyService.submitSurveyResponse(id, currentUser.getId(), completionCode, durationSeconds);
        return ResponseEntity.ok(ApiResponse.ok("Chúc mừng bạn đã hoàn thành khảo sát và nhận thưởng thành công!", "SUBMISSION_SUCCESS"));
    }
}
