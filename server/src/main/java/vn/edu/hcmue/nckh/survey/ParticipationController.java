package vn.edu.hcmue.nckh.survey;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.hcmue.nckh.auth.ClientIpResolver;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.survey.dto.ActiveAttemptLookupResponse;
import vn.edu.hcmue.nckh.survey.dto.AttemptSubmissionResponse;
import vn.edu.hcmue.nckh.survey.dto.MyParticipationsResponse;
import vn.edu.hcmue.nckh.survey.dto.StartAttemptRequest;
import vn.edu.hcmue.nckh.survey.dto.SubmitAttemptRequest;
import vn.edu.hcmue.nckh.survey.dto.SurveyAttemptResponse;
import vn.edu.hcmue.nckh.user.User;

@RestController
@RequestMapping("/api")
@Tag(name = "Participations", description = "Quản lý lượt tham gia khảo sát, giữ suất TTL và hạn mức ngày (S4-01)")
public class ParticipationController {

    private final ParticipationService participationService;
    private final AttemptSubmissionService attemptSubmissionService;
    private final ClientIpResolver clientIpResolver;

    public ParticipationController(
            ParticipationService participationService,
            AttemptSubmissionService attemptSubmissionService,
            ClientIpResolver clientIpResolver
    ) {
        this.participationService = participationService;
        this.attemptSubmissionService = attemptSubmissionService;
        this.clientIpResolver = clientIpResolver;
    }

    @PostMapping("/surveys/{id}/attempts/start")
    @Operation(summary = "Bắt đầu lượt làm khảo sát và giữ suất + ngân sách có TTL theo giờ server")
    public ResponseEntity<ApiResponse<SurveyAttemptResponse>> startAttempt(
            @PathVariable Long id,
            @RequestBody(required = false) StartAttemptRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        SurveyAttemptResponse response = participationService.startAttempt(
                id,
                principal.getId(),
                request,
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                response,
                "Đã giữ suất thành công. Vui lòng hoàn thành biểu mẫu trong thời gian đếm ngược."
        ));
    }

    @GetMapping("/surveys/{id}/attempts/active")
    @Operation(summary = "Kiểm tra lượt làm đang giữ suất của sinh viên hiện tại trên khảo sát")
    public ResponseEntity<ApiResponse<ActiveAttemptLookupResponse>> getActiveAttempt(
            @PathVariable Long id,
            @AuthenticationPrincipal User currentUser
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        return ResponseEntity.ok(ApiResponse.ok(
                participationService.getActiveAttempt(id, principal.getId())
        ));
    }

    @PostMapping("/surveys/{id}/attempts/{attemptId}/abandon")
    @Operation(summary = "Chủ lượt làm hủy lượt đang mở để trả suất (không reset hạn mức ngày/24h)")
    public ResponseEntity<ApiResponse<SurveyAttemptResponse>> abandonAttempt(
            @PathVariable Long id,
            @PathVariable Long attemptId,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        SurveyAttemptResponse response = participationService.abandonAttempt(
                id,
                attemptId,
                principal.getId(),
                clientIpResolver.resolve(httpRequest)
        );
        return ResponseEntity.ok(ApiResponse.ok(
                response,
                "Đã hủy lượt làm và giải phóng suất về khảo sát."
        ));
    }

    @PostMapping("/surveys/{id}/attempts/{attemptId}/submit")
    @Operation(summary = "Nộp mã xác nhận hoàn thành trên lượt làm ATT_STARTED và chuyển sang chờ duyệt (JP)")
    public ResponseEntity<ApiResponse<AttemptSubmissionResponse>> submitAttempt(
            @PathVariable Long id,
            @PathVariable Long attemptId,
            @RequestBody(required = false) SubmitAttemptRequest request,
            @AuthenticationPrincipal User currentUser,
            HttpServletRequest httpRequest
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        AttemptSubmissionResponse response = attemptSubmissionService.submitAttempt(
                id,
                attemptId,
                principal.getId(),
                request,
                clientIpResolver.resolve(httpRequest)
        );
        String msg = response.tooFastFlag()
                ? "Đã ghi nhận bài làm. Do thời gian làm ngắn hơn 50% ước tính, phản hồi được chuyển kiểm duyệt thủ công."
                : "Đã nộp mã xác nhận thành công. Phản hồi đang chờ người đăng duyệt (thưởng đang ở trạng thái chờ duyệt).";
        return ResponseEntity.ok(ApiResponse.ok(response, msg));
    }

    @GetMapping("/participations/me")
    @Operation(summary = "Lịch sử lượt làm khảo sát và hạn mức ngày/đồng thời của sinh viên hiện tại")
    public ResponseEntity<ApiResponse<MyParticipationsResponse>> listMyParticipations(
            @AuthenticationPrincipal User currentUser
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        return ResponseEntity.ok(ApiResponse.ok(
                participationService.listMyParticipations(principal.getId())
        ));
    }
}
