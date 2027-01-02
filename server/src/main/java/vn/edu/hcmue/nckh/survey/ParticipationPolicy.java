package vn.edu.hcmue.nckh.survey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.edu.hcmue.nckh.pricing.PricingEngine;
import vn.edu.hcmue.nckh.survey.dto.SurveyAttemptResponse;

import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

/**
 * Shared S4-01 participation/attempt policy configuration, CSPRNG ref generator,
 * and quota/row-mapping helpers.
 */
@Component
public class ParticipationPolicy {

    public static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    public static final String STATE_STARTED = "ATT_STARTED";
    public static final String STATE_EXPIRED = "ATT_EXPIRED";
    public static final String STATE_ABANDONED = "ATT_ABANDONED";
    public static final String STATE_CODE_LOCKED = "ATT_CODE_LOCKED";
    public static final String STATE_CANCELLED = "ATT_CANCELLED";
    public static final String STATE_SUBMITTED = "ATT_SUBMITTED";

    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final int ATTEMPT_REF_RANDOM_LENGTH = 12;

    private final SecureRandom secureRandom = new SecureRandom();
    private final JdbcTemplate jdbcTemplate;
    private final long minTtlMinutes;
    private final long minRemainingSecondsForStart;
    private final int maxConcurrentAttempts;
    private final int maxDailyStarts;
    private final int maxSurveyStarts24h;

    public ParticipationPolicy(
            JdbcTemplate jdbcTemplate,
            @Value("${app.participation.min-ttl-minutes:15}") long minTtlMinutes,
            @Value("${app.participation.min-remaining-seconds-for-start:60}") long minRemainingSecondsForStart,
            @Value("${app.participation.max-concurrent-attempts:2}") int maxConcurrentAttempts,
            @Value("${app.participation.max-daily-starts:10}") int maxDailyStarts,
            @Value("${app.participation.max-survey-starts-24h:3}") int maxSurveyStarts24h
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.minTtlMinutes = minTtlMinutes;
        this.minRemainingSecondsForStart = minRemainingSecondsForStart;
        this.maxConcurrentAttempts = maxConcurrentAttempts;
        this.maxDailyStarts = maxDailyStarts;
        this.maxSurveyStarts24h = maxSurveyStarts24h;
    }

    public long minTtlMinutes() {
        return minTtlMinutes;
    }

    public long minRemainingSecondsForStart() {
        return minRemainingSecondsForStart;
    }

    public int maxConcurrentAttempts() {
        return maxConcurrentAttempts;
    }

    public int maxDailyStarts() {
        return maxDailyStarts;
    }

    public int maxSurveyStarts24h() {
        return maxSurveyStarts24h;
    }

    public String generateAttemptRef() {
        StringBuilder sb = new StringBuilder("ATT-");
        for (int i = 0; i < ATTEMPT_REF_RANDOM_LENGTH; i++) {
            sb.append(BASE32_ALPHABET.charAt(secureRandom.nextInt(BASE32_ALPHABET.length())));
        }
        return sb.toString();
    }

    public Instant getDbNowMicros() {
        Timestamp ts = jdbcTemplate.queryForObject("SELECT clock_timestamp()", Timestamp.class);
        Instant now = ts == null ? Instant.now() : ts.toInstant();
        return now.truncatedTo(ChronoUnit.MICROS);
    }

    public int countDailyStartsVn(long studentId, Instant opNow) {
        ZonedDateTime vnNow = opNow.atZone(VN_ZONE);
        Instant dayStart = vnNow.toLocalDate().atStartOfDay(VN_ZONE).toInstant();
        Instant dayEnd = vnNow.toLocalDate().plusDays(1).atStartOfDay(VN_ZONE).toInstant();
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attempts WHERE student_id = ? AND started_at >= ? AND started_at < ?",
                Integer.class,
                studentId,
                Timestamp.from(dayStart),
                Timestamp.from(dayEnd)
        );
        return count == null ? 0 : count;
    }

    public int countConcurrentActiveAttempts(long studentId, Instant opNow) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attempts WHERE student_id = ? AND state = ? AND expires_at > ?",
                Integer.class,
                studentId,
                STATE_STARTED,
                Timestamp.from(opNow)
        );
        return count == null ? 0 : count;
    }

    public int countSurveyStartsLast24h(long studentId, long surveyId, Instant opNow) {
        Instant windowStart = opNow.minus(Duration.ofHours(24));
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attempts WHERE student_id = ? AND survey_id = ? AND started_at >= ?",
                Integer.class,
                studentId,
                surveyId,
                Timestamp.from(windowStart)
        );
        return count == null ? 0 : count;
    }

    public int countLiveActiveAttemptsForSurvey(long surveyId, Instant opNow) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attempts WHERE survey_id = ? AND state = ? AND expires_at > ?",
                Integer.class,
                surveyId,
                STATE_STARTED,
                Timestamp.from(opNow)
        );
        return count == null ? 0 : count;
    }

    /**
     * Occupied slots beyond surveys.current_responses: live ATT_STARTED attempts plus
     * submissions not yet finalized as REJECTED_FINAL (PENDING, MANUAL_REVIEW, REJECTED, DISPUTED).
     */
    public int countInFlightSlotsForSurvey(long surveyId, Instant opNow) {
        int activeAttempts = countLiveActiveAttemptsForSurvey(surveyId, opNow);
        Integer inFlightSubmissions = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM submissions WHERE survey_id = ? AND status IN ('PENDING', 'MANUAL_REVIEW', 'REJECTED', 'DISPUTED')",
                Integer.class,
                surveyId
        );
        return activeAttempts + (inFlightSubmissions == null ? 0 : inFlightSubmissions);
    }

    public SurveyAttemptResponse mapAttemptRow(
            ResultSet rs,
            Instant serverNow,
            int dailyStartsUsed,
            int concurrentActiveCount
    ) throws SQLException {
        Instant startedAt = getInstant(rs, "started_at");
        Instant expiresAt = getInstant(rs, "expires_at");
        String state = rs.getString("state");
        long remainingSeconds = STATE_STARTED.equals(state) && expiresAt != null && expiresAt.isAfter(serverNow)
                ? Duration.between(serverNow, expiresAt).getSeconds()
                : 0L;

        return new SurveyAttemptResponse(
                rs.getLong("id"),
                rs.getLong("participation_id"),
                rs.getLong("survey_id"),
                rs.getString("survey_title"),
                rs.getString("attempt_ref"),
                rs.getInt("sequence"),
                state,
                startedAt,
                expiresAt,
                serverNow,
                remainingSeconds,
                rs.getInt("min_duration_seconds"),
                rs.getLong("reserved_reward_vnd"),
                rs.getString("external_form_url"),
                getInstant(rs, "ended_at"),
                rs.getString("end_reason"),
                dailyStartsUsed,
                maxDailyStarts,
                concurrentActiveCount,
                maxConcurrentAttempts,
                PricingEngine.RELEASE_MODE_SIMULATED
        );
    }

    public static Instant getInstant(ResultSet rs, String col) throws SQLException {
        Timestamp ts = rs.getTimestamp(col);
        return ts == null ? null : ts.toInstant();
    }
}
