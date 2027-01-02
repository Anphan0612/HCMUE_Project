package vn.edu.hcmue.nckh.survey.dto;

import java.time.Instant;

/**
 * Submission item shown to survey creators and verified admins for cross-referencing
 * external form responses via attemptRef. Never exposes raw completion codes.
 */
public record SurveySubmissionReviewItem(
        Long submissionId,
        Long surveyId,
        String surveyTitle,
        Long attemptId,
        String attemptRef,
        Long studentId,
        String studentDisplayName,
        String studentMaskedEmail,
        String studentMssv,
        int durationSeconds,
        Integer minDurationSeconds,
        boolean tooFastFlag,
        String status,
        Instant submittedAt,
        Instant autoApproveDueAt,
        Instant reviewedAt,
        String reviewerRole,
        String rejectionReasonCode,
        String rejectionReason,
        String reviewNote,
        Instant rejectionNoticeAt,
        Instant appealDeadlineAt,
        Long reservedPriceVnd,
        Long reservedRewardVnd,
        Long reservedFeeVnd,
        Long decisionJournalId,
        String releaseMode
) {}
