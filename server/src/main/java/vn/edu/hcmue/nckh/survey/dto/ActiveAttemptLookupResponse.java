package vn.edu.hcmue.nckh.survey.dto;

import java.time.Instant;

/**
 * Non-null lookup envelope for GET /api/surveys/{id}/attempts/active so frontend
 * parseJsonEnvelope() always receives a non-null data payload.
 */
public record ActiveAttemptLookupResponse(
        boolean hasActiveAttempt,
        SurveyAttemptResponse attempt,
        Instant serverNow,
        int dailyStartsUsed,
        int dailyStartsLimit,
        int concurrentActiveCount,
        int concurrentActiveLimit
) {}
