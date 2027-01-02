package vn.edu.hcmue.nckh.survey.dto;

import java.time.Instant;

/**
 * Submission history item visible strictly to the participating student (S4-03).
 * Never exposes secretCompletionCode or internal reviewer notes.
 */
public record StudentSubmissionHistoryItem(
        Long submissionId,
        Long surveyId,
        String surveyTitle,
        String attemptRef,
        String status,
        boolean tooFastFlag,
        int durationSeconds,
        Integer minDurationSeconds,
        Long reservedRewardVnd,
        Instant submittedAt,
        Instant autoApproveDueAt,
        Instant reviewedAt,
        String reviewerRole,
        String rejectionReasonCode,
        String rejectionReason,
        Instant rejectionNoticeAt,
        Instant appealDeadlineAt,
        String releaseMode
) {}
