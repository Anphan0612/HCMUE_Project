package vn.edu.hcmue.nckh.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.auth.otp.OtpRepository;

/**
 * Isolated transaction helper so OTP creation, tiered rate-limit checks,
 * failed delivery invalidation, failed attempt increments, and atomic consumption
 * commit independently of business exceptions and external SMTP I/O.
 *
 * All deadlines and sliding windows are evaluated strictly using PostgreSQL
 * clock_timestamp() after acquiring transaction-scoped advisory locks in canonical order.
 */
@Service
public class OtpAttemptService {

    public static final String BUCKET_GLOBAL_SEND = "GLOBAL_SEND";
    public static final String BUCKET_IP_SEND = "IP_SEND";
    public static final String BUCKET_EMAIL_SEND = "EMAIL_SEND";
    public static final String BUCKET_IP_VERIFY = "IP_VERIFY";

    private static final int ONE_HOUR_SECONDS = 3600;
    private static final int FIFTEEN_MINUTES_SECONDS = 900;

    public enum LimitRejection {
        NONE,
        GLOBAL_HOURLY,
        IP_HOURLY,
        EMAIL_COOLDOWN,
        EMAIL_HOURLY
    }

    public record ChallengeCreationResult(
            Long otpId,
            Long emailSendEventId,
            LimitRejection rejection
    ) {
        public boolean isCreated() {
            return rejection == LimitRejection.NONE && otpId != null;
        }

        public static ChallengeCreationResult created(Long otpId, Long emailSendEventId) {
            return new ChallengeCreationResult(otpId, emailSendEventId, LimitRejection.NONE);
        }

        public static ChallengeCreationResult rejected(LimitRejection rejection) {
            return new ChallengeCreationResult(null, null, rejection);
        }
    }

    private final OtpRepository otpRepository;
    private final JdbcTemplate jdbcTemplate;

    public OtpAttemptService(OtpRepository otpRepository, JdbcTemplate jdbcTemplate) {
        this.otpRepository = otpRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ChallengeCreationResult createChallenge(
            String normalizedEmail,
            String purpose,
            String clientIp,
            String challengeNonce,
            String otpHmac,
            int expirationMinutes,
            int maxAttempts,
            int resendCooldownSeconds,
            int hourlySendLimit,
            int ipHourlySendLimit,
            int globalHourlySendLimit
    ) {
        String ipKey = (clientIp == null || clientIp.isBlank()) ? ClientIpResolver.UNKNOWN_IP : clientIp;
        String emailBucketKey = purpose + ":" + normalizedEmail;

        // Acquire advisory locks in strict canonical order (GLOBAL -> IP -> EMAIL) to prevent deadlocks
        acquireAdvisoryLock("OTP_GLOBAL_SEND");
        acquireAdvisoryLock("OTP_IP_SEND:" + ipKey);
        acquireAdvisoryLock("OTP_EMAIL:" + emailBucketKey);

        long globalRecent = countEventsWithinSeconds(BUCKET_GLOBAL_SEND, "ALL", ONE_HOUR_SECONDS);
        if (globalRecent >= globalHourlySendLimit) {
            return ChallengeCreationResult.rejected(LimitRejection.GLOBAL_HOURLY);
        }

        long ipRecent = countEventsWithinSeconds(BUCKET_IP_SEND, ipKey, ONE_HOUR_SECONDS);
        if (ipRecent >= ipHourlySendLimit) {
            return ChallengeCreationResult.rejected(LimitRejection.IP_HOURLY);
        }

        if (resendCooldownSeconds > 0) {
            long emailCooldownRecent = countEventsWithinSeconds(BUCKET_EMAIL_SEND, emailBucketKey, resendCooldownSeconds);
            if (emailCooldownRecent > 0) {
                return ChallengeCreationResult.rejected(LimitRejection.EMAIL_COOLDOWN);
            }
        }

        long emailHourlyRecent = countEventsWithinSeconds(BUCKET_EMAIL_SEND, emailBucketKey, ONE_HOUR_SECONDS);
        if (emailHourlyRecent >= hourlySendLimit) {
            return ChallengeCreationResult.rejected(LimitRejection.EMAIL_HOURLY);
        }

        // Invalidate any active challenge before inserting the new one (enforced by partial unique index)
        otpRepository.invalidateActiveChallenges(normalizedEmail, purpose);

        Long otpId = jdbcTemplate.queryForObject(
                """
                INSERT INTO otps (
                    email, purpose, challenge_nonce, otp_hash,
                    attempts, max_attempts, expires_at, verified, created_at
                )
                VALUES (
                    ?, ?, ?, ?,
                    0, ?, clock_timestamp() + (? * interval '1 minute'), false, clock_timestamp()
                )
                RETURNING id
                """,
                Long.class,
                normalizedEmail,
                purpose,
                challengeNonce,
                otpHmac,
                maxAttempts,
                expirationMinutes
        );

        insertRateLimitEvent(BUCKET_GLOBAL_SEND, "ALL");
        insertRateLimitEvent(BUCKET_IP_SEND, ipKey);
        Long emailSendEventId = insertRateLimitEvent(BUCKET_EMAIL_SEND, emailBucketKey);

        return ChallengeCreationResult.created(otpId, emailSendEventId);
    }

    /**
     * Marks an undelivered OTP challenge as invalidated (preserving audit trail, never deleting
     * from otps) and releases only the EMAIL_SEND cooldown event so a legitimate student hit by
     * a transient 503 SMTP error can retry without waiting 60s, while IP/global events remain.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void discardUndeliveredChallenge(Long otpId, Long emailSendEventId) {
        if (otpId != null) {
            jdbcTemplate.update(
                    """
                    UPDATE otps
                    SET invalidated_at = clock_timestamp()
                    WHERE id = ?
                      AND verified = false
                      AND invalidated_at IS NULL
                    """,
                    otpId
            );
        }
        if (emailSendEventId != null) {
            jdbcTemplate.update(
                    """
                    DELETE FROM otp_rate_limit_events
                    WHERE id = ?
                      AND bucket_type = ?
                    """,
                    emailSendEventId,
                    BUCKET_EMAIL_SEND
            );
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean checkAndRecordVerifyRateLimit(String clientIp, int ipVerifyLimit15m) {
        String ipKey = (clientIp == null || clientIp.isBlank()) ? ClientIpResolver.UNKNOWN_IP : clientIp;
        acquireAdvisoryLock("OTP_IP_VERIFY:" + ipKey);

        long recentVerifies = countEventsWithinSeconds(BUCKET_IP_VERIFY, ipKey, FIFTEEN_MINUTES_SECONDS);
        if (recentVerifies >= ipVerifyLimit15m) {
            return false;
        }

        insertRateLimitEvent(BUCKET_IP_VERIFY, ipKey);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailedAttempt(Long otpId) {
        otpRepository.incrementAttemptsAtomically(otpId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean consumeAtomically(Long otpId, String expectedHmac) {
        return otpRepository.consumeAtomically(otpId, expectedHmac) == 1;
    }

    private void acquireAdvisoryLock(String lockKey) {
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                rs -> {
                    rs.next();
                    return null;
                },
                lockKey
        );
    }

    private long countEventsWithinSeconds(String bucketType, String bucketKey, int windowSeconds) {
        Long count = jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM otp_rate_limit_events
                WHERE bucket_type = ?
                  AND bucket_key = ?
                  AND created_at > clock_timestamp() - (? * interval '1 second')
                """,
                Long.class,
                bucketType,
                bucketKey,
                windowSeconds
        );
        return count == null ? 0L : count;
    }

    private Long insertRateLimitEvent(String bucketType, String bucketKey) {
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO otp_rate_limit_events (bucket_type, bucket_key, created_at)
                VALUES (?, ?, clock_timestamp())
                RETURNING id
                """,
                Long.class,
                bucketType,
                bucketKey
        );
    }
}
