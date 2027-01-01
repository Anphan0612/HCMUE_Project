package vn.edu.hcmue.nckh.survey.dto;

import java.time.Instant;

/**
 * Student-facing representation of a survey participation attempt (S4-01).
 * Never exposes secretCompletionCode, creator email, or other students' data.
 */
public record SurveyAttemptResponse(
        Long attemptId,
        Long participationId,
        Long surveyId,
        String surveyTitle,
        String attemptRef,
        int sequence,
        String state,
        Instant startedAt,
        Instant expiresAt,
        Instant serverNow,
        long remainingSeconds,
        int minDurationSeconds,
        long reservedRewardVnd,
        String externalFormUrl,
        Instant endedAt,
        String endReason,
        int dailyStartsUsed,
        int dailyStartsLimit,
        int concurrentActiveCount,
        int concurrentActiveLimit,
        String releaseMode
) {}
