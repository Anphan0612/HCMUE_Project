package vn.edu.hcmue.nckh.wallet;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.wallet.dto.WalletPendingBreakdown;
import vn.edu.hcmue.nckh.wallet.dto.WalletSummaryResponse;

/**
 * Facade delegating all wallet mutations to the immutable double-entry LedgerService (S3-02).
 * Direct unguarded user self-topup is disabled; test balances are granted strictly via
 * AdminLedgerController in SIMULATED mode with audit logging.
 */
@Service
public class WalletService {

    private final LedgerService ledgerService;

    public WalletService(LedgerService ledgerService) {
        this.ledgerService = ledgerService;
    }

    @Transactional
    public WalletSummaryResponse getWalletSummary(Long userId) {
        return ledgerService.getWalletSummary(userId);
    }

    @Transactional
    public void holdBudget(Long userId, long amount, String surveyTitle) {
        ledgerService.holdBudget(userId, amount, null, surveyTitle, null);
    }

    @Transactional
    public void rewardStudent(Long studentId, long rewardAmount, String surveyTitle) {
        ledgerService.rewardStudent(studentId, rewardAmount, null, surveyTitle);
    }

    @Transactional
    public void rewardStudent(Long studentId, long rewardAmount, Long surveyId, String surveyTitle) {
        ledgerService.rewardStudent(studentId, rewardAmount, surveyId, surveyTitle);
    }

    @Transactional
    public void settleSurveySubmissionFromHold(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            String surveyTitle
    ) {
        settleSurveySubmissionFromHold(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                surveyTitle,
                false
        );
    }

    @Transactional
    public void settleSurveySubmissionFromHold(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            String surveyTitle,
            boolean hasMoreActiveAttempts
    ) {
        ledgerService.settleSurveySubmissionFromHold(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                surveyTitle,
                hasMoreActiveAttempts
        );
    }

    @Transactional
    public long reserveAttemptBudget(
            long creatorId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long studentId,
            String attemptRef,
            String surveyTitle
    ) {
        return ledgerService.reserveAttemptBudget(
                creatorId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                studentId,
                attemptRef,
                surveyTitle
        );
    }

    @Transactional
    public long releaseAttemptBudget(
            long creatorId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long actorUserId,
            String attemptRef,
            String reason
    ) {
        return ledgerService.releaseAttemptBudget(
                creatorId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                actorUserId,
                attemptRef,
                reason
        );
    }

    @Transactional
    public void settleSurveyAttemptFromReserved(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            String attemptRef,
            String surveyTitle,
            boolean hasMoreActiveAttempts
    ) {
        ledgerService.settleSurveyAttemptFromReserved(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                attemptRef,
                surveyTitle,
                hasMoreActiveAttempts
        );
    }

    @Transactional
    public long moveAttemptReserveToStudentPending(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            String attemptRef,
            String surveyTitle,
            boolean hasMoreInFlightObligations
    ) {
        return ledgerService.moveAttemptReserveToStudentPending(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                attemptRef,
                surveyTitle,
                hasMoreInFlightObligations
        );
    }

    @Transactional(readOnly = true)
    public WalletPendingBreakdown computeWalletPendingBreakdown(Long userId) {
        return ledgerService.computeWalletPendingBreakdown(userId);
    }

    @Transactional
    public long approvePendingSubmission(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            long actorUserId,
            String attemptRef,
            String surveyTitle,
            boolean hasMoreInFlightObligations
    ) {
        return approvePendingSubmission(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                actorUserId,
                attemptRef,
                surveyTitle,
                hasMoreInFlightObligations,
                null
        );
    }

    @Transactional
    public long approvePendingSubmission(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            long actorUserId,
            String attemptRef,
            String surveyTitle,
            boolean hasMoreInFlightObligations,
            Long submissionId
    ) {
        return ledgerService.approvePendingSubmission(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                actorUserId,
                attemptRef,
                surveyTitle,
                hasMoreInFlightObligations,
                submissionId
        );
    }

    @Transactional
    public long rejectPendingSubmission(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            long actorUserId,
            String attemptRef,
            String surveyTitle
    ) {
        return rejectPendingSubmission(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                actorUserId,
                attemptRef,
                surveyTitle,
                null
        );
    }

    @Transactional
    public long rejectPendingSubmission(
            long creatorId,
            long studentId,
            long surveyId,
            long holdId,
            long pricePerResponseVnd,
            long rewardPerResponseVnd,
            long platformFeePerResponseVnd,
            long actorUserId,
            String attemptRef,
            String surveyTitle,
            Long submissionId
    ) {
        return ledgerService.rejectPendingSubmission(
                creatorId,
                studentId,
                surveyId,
                holdId,
                pricePerResponseVnd,
                rewardPerResponseVnd,
                platformFeePerResponseVnd,
                actorUserId,
                attemptRef,
                surveyTitle,
                submissionId
        );
    }

    @Transactional
    public void requestWithdrawal(Long userId, long amount, String bankInfo, String idempotencyKey) {
        ledgerService.requestWithdrawal(userId, amount, bankInfo, idempotencyKey);
    }
}
