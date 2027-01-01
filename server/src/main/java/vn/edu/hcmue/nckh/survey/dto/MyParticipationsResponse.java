package vn.edu.hcmue.nckh.survey.dto;

import java.time.Instant;
import java.util.List;

/**
 * Authenticated student's own participation/attempt history and quota snapshot (S4-01).
 */
public record MyParticipationsResponse(
        Instant serverNow,
        int dailyStartsUsed,
        int dailyStartsLimit,
        int concurrentActiveCount,
        int concurrentActiveLimit,
        List<SurveyAttemptResponse> attempts
) {}
