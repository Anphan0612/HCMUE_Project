package vn.edu.hcmue.nckh.admin;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.auth.ClientIpResolver;

/**
 * Persists admin login/MFA failure counters and per-IP login rate-limit events
 * in independent REQUIRES_NEW transactions so BusinessException responses never
 * roll back brute-force counters.
 */
@Service
public class AdminAttemptService {

    public static final String BUCKET_ADMIN_LOGIN_IP = "ADMIN_LOGIN_IP";
    private static final int FIFTEEN_MINUTES_SECONDS = 900;

    private final JdbcTemplate jdbcTemplate;

    public AdminAttemptService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean checkAndRecordAdminLoginIpRateLimit(String clientIp, int ipLimit15m) {
        String ipKey = (clientIp == null || clientIp.isBlank()) ? ClientIpResolver.UNKNOWN_IP : clientIp;
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                rs -> {
                    rs.next();
                    return null;
                },
                "ADMIN_LOGIN_IP:" + ipKey
        );

        Long recent = jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM otp_rate_limit_events
                WHERE bucket_type = ?
                  AND bucket_key = ?
                  AND created_at > clock_timestamp() - (? * interval '1 second')
                """,
                Long.class,
                BUCKET_ADMIN_LOGIN_IP,
                ipKey,
                FIFTEEN_MINUTES_SECONDS
        );
        if (recent != null && recent >= ipLimit15m) {
            return false;
        }

        jdbcTemplate.update(
                """
                INSERT INTO otp_rate_limit_events (bucket_type, bucket_key, created_at)
                VALUES (?, ?, clock_timestamp())
                """,
                BUCKET_ADMIN_LOGIN_IP,
                ipKey
        );
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int recordFailedLogin(Long userId, int maxAttempts, int lockoutMinutes) {
        Integer attempts = jdbcTemplate.queryForObject(
                """
                UPDATE admin_credentials
                SET failed_login_attempts = CASE
                        WHEN login_locked_until IS NOT NULL AND login_locked_until <= clock_timestamp() THEN 1
                        ELSE failed_login_attempts + 1
                    END,
                    login_locked_until = CASE
                        WHEN (CASE
                                  WHEN login_locked_until IS NOT NULL AND login_locked_until <= clock_timestamp() THEN 1
                                  ELSE failed_login_attempts + 1
                              END) >= ?
                        THEN clock_timestamp() + (? * interval '1 minute')
                        ELSE NULL
                    END,
                    updated_at = clock_timestamp()
                WHERE user_id = ?
                RETURNING failed_login_attempts
                """,
                Integer.class,
                maxAttempts,
                lockoutMinutes,
                userId
        );
        return attempts == null ? 0 : attempts;
    }

    @Transactional
    public void resetFailedLogins(Long userId) {
        jdbcTemplate.update(
                """
                UPDATE admin_credentials
                SET failed_login_attempts = 0,
                    login_locked_until = NULL,
                    updated_at = clock_timestamp()
                WHERE user_id = ?
                """,
                userId
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int recordFailedMfa(Long userId, int maxAttempts, int lockoutMinutes) {
        Integer attempts = jdbcTemplate.queryForObject(
                """
                UPDATE admin_mfa_secrets
                SET failed_attempts = CASE
                        WHEN locked_until IS NOT NULL AND locked_until <= clock_timestamp() THEN 1
                        ELSE failed_attempts + 1
                    END,
                    locked_until = CASE
                        WHEN (CASE
                                  WHEN locked_until IS NOT NULL AND locked_until <= clock_timestamp() THEN 1
                                  ELSE failed_attempts + 1
                              END) >= ?
                        THEN clock_timestamp() + (? * interval '1 minute')
                        ELSE NULL
                    END,
                    updated_at = clock_timestamp()
                WHERE user_id = ?
                RETURNING failed_attempts
                """,
                Integer.class,
                maxAttempts,
                lockoutMinutes,
                userId
        );
        return attempts == null ? 0 : attempts;
    }
}
