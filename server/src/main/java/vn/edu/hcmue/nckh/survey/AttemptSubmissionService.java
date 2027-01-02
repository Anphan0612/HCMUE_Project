package vn.edu.hcmue.nckh.survey;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.survey.dto.AttemptSubmissionResponse;
import vn.edu.hcmue.nckh.survey.dto.SubmitAttemptRequest;

/**
 * Non-transactional orchestrator for S4-02 attempt-backed completion code submission.
 * Ensures wrong-code counters, code-lock releases, and expiry releases commit cleanly
 * before translating failure outcomes into HTTP BusinessExceptions.
 */
@Service
public class AttemptSubmissionService {

    private static final Logger log = LoggerFactory.getLogger(AttemptSubmissionService.class);

    private final AttemptExpiryService attemptExpiryService;
    private final AttemptSubmissionTxService attemptSubmissionTxService;

    public AttemptSubmissionService(
            AttemptExpiryService attemptExpiryService,
            AttemptSubmissionTxService attemptSubmissionTxService
    ) {
        this.attemptExpiryService = attemptExpiryService;
        this.attemptSubmissionTxService = attemptSubmissionTxService;
    }

    public AttemptSubmissionResponse submitAttempt(
            long surveyId,
            long attemptId,
            long studentId,
            SubmitAttemptRequest request,
            String clientIp
    ) {
        attemptExpiryService.expireOverdueForStudent(studentId);
        AttemptSubmissionTxService.SubmitAttemptOutcome outcome =
                attemptSubmissionTxService.submitAttemptTx(surveyId, attemptId, studentId, request, clientIp);

        if (outcome instanceof AttemptSubmissionTxService.Submitted submitted) {
            return submitted.response();
        }
        if (outcome instanceof AttemptSubmissionTxService.WrongCode wrong) {
            throw new BusinessException(
                    "Mã xác nhận hoàn thành không chính xác (không phải mã OTP đăng nhập email). Bạn còn "
                            + wrong.attemptsRemaining() + "/" + wrong.allowedAttempts() + " lần thử.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_COMPLETION_CODE"
            );
        }
        if (outcome instanceof AttemptSubmissionTxService.CodeLocked locked) {
            throw new BusinessException(
                    "Bạn đã nhập sai mã xác nhận " + locked.attemptsUsed() + "/" + locked.allowedAttempts()
                            + " lần. Lượt tham gia đã bị khóa và suất đã được giải phóng.",
                    HttpStatus.FORBIDDEN,
                    "PARTICIPATION_CODE_LOCKED"
            );
        }
        try {
            attemptExpiryService.expireSingleAttempt(attemptId);
        } catch (Exception ex) {
            log.warn("Post-submit expiry cleanup deferred for attempt #{}: {}", attemptId, ex.getMessage());
        }
        throw new BusinessException(
                "Lượt làm đã quá thời hạn giữ suất nên không thể nộp mã.",
                HttpStatus.CONFLICT,
                "ATTEMPT_EXPIRED"
        );
    }
}
