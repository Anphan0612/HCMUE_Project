package vn.edu.hcmue.nckh.survey;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vn.edu.hcmue.nckh.survey.dto.ActiveAttemptLookupResponse;
import vn.edu.hcmue.nckh.survey.dto.MyParticipationsResponse;
import vn.edu.hcmue.nckh.survey.dto.StartAttemptRequest;
import vn.edu.hcmue.nckh.survey.dto.SurveyAttemptResponse;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * Non-transactional orchestrator for S4-01 participation/attempt endpoints.
 * Expires overdue attempts for the calling student in isolated REQUIRES_NEW transactions
 * BEFORE acquiring any survey/quota locks inside ParticipationTxService.
 */
@Service
public class ParticipationService {

    private static final int MY_PARTICIPATIONS_LIMIT = 50;

    private final AttemptExpiryService attemptExpiryService;
    private final ParticipationTxService participationTxService;
    private final ParticipationPolicy policy;
    private final JdbcTemplate jdbcTemplate;

    public ParticipationService(
            AttemptExpiryService attemptExpiryService,
            ParticipationTxService participationTxService,
            ParticipationPolicy policy,
            JdbcTemplate jdbcTemplate
    ) {
        this.attemptExpiryService = attemptExpiryService;
        this.participationTxService = participationTxService;
        this.policy = policy;
        this.jdbcTemplate = jdbcTemplate;
    }

    public SurveyAttemptResponse startAttempt(
            long surveyId,
            long studentId,
            StartAttemptRequest request,
            String clientIp
    ) {
        attemptExpiryService.expireOverdueForStudent(studentId);
        return participationTxService.startAttemptTx(surveyId, studentId, request, clientIp);
    }

    public SurveyAttemptResponse abandonAttempt(
            long surveyId,
            long attemptId,
            long studentId,
            String clientIp
    ) {
        attemptExpiryService.expireOverdueForStudent(studentId);
        return participationTxService.abandonAttemptTx(surveyId, attemptId, studentId, clientIp);
    }

    public ActiveAttemptLookupResponse getActiveAttempt(long surveyId, long studentId) {
        attemptExpiryService.expireOverdueForStudent(studentId);
        Instant serverNow = policy.getDbNowMicros();
        int dailyStarts = policy.countDailyStartsVn(studentId, serverNow);
        int concurrentActive = policy.countConcurrentActiveAttempts(studentId, serverNow);

        List<SurveyAttemptResponse> matches = jdbcTemplate.query(
                ParticipationTxService.attemptSelectSql()
                        + " WHERE a.survey_id = ? AND a.student_id = ? AND a.state = ? AND a.expires_at > ?"
                        + " ORDER BY a.id DESC LIMIT 1",
                (rs, rowNum) -> policy.mapAttemptRow(rs, serverNow, dailyStarts, concurrentActive),
                surveyId,
                studentId,
                ParticipationPolicy.STATE_STARTED,
                Timestamp.from(serverNow)
        );
        SurveyAttemptResponse active = matches.isEmpty() ? null : matches.get(0);
        return new ActiveAttemptLookupResponse(
                active != null,
                active,
                serverNow,
                dailyStarts,
                policy.maxDailyStarts(),
                concurrentActive,
                policy.maxConcurrentAttempts()
        );
    }

    public MyParticipationsResponse listMyParticipations(long studentId) {
        attemptExpiryService.expireOverdueForStudent(studentId);
        Instant serverNow = policy.getDbNowMicros();
        int dailyStarts = policy.countDailyStartsVn(studentId, serverNow);
        int concurrentActive = policy.countConcurrentActiveAttempts(studentId, serverNow);

        List<SurveyAttemptResponse> attempts = jdbcTemplate.query(
                ParticipationTxService.attemptSelectSql()
                        + " WHERE a.student_id = ?"
                        + " ORDER BY a.started_at DESC, a.id DESC LIMIT ?",
                (rs, rowNum) -> policy.mapAttemptRow(rs, serverNow, dailyStarts, concurrentActive),
                studentId,
                MY_PARTICIPATIONS_LIMIT
        );
        return new MyParticipationsResponse(
                serverNow,
                dailyStarts,
                policy.maxDailyStarts(),
                concurrentActive,
                policy.maxConcurrentAttempts(),
                attempts
        );
    }
}
