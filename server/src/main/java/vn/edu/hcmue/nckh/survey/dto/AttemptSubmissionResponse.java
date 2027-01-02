package vn.edu.hcmue.nckh.survey.dto;

import java.time.Instant;

/**
 * Student-facing confirmation returned after submitting a completion code on an active attempt (S4-02).
 * Strictly omits secretCompletionCode, creator email, and internal pricing split (P/F).
 */
public record AttemptSubmissionResponse(
        Long submissionId,
        Long attemptId,
        Long participationId,
        Long surveyId,
        String surveyTitle,
        String attemptRef,
        String attemptState,
        String submissionStatus,
        boolean tooFastFlag,
        int elapsedSeconds,
        int minDurationSeconds,
        long reservedRewardVnd,
        Instant submittedAt,
        Instant autoApproveDueAt,
        Instant serverNow,
        int codeAttemptsUsed,
        int allowedCodeAttempts,
        String releaseMode
) {}
