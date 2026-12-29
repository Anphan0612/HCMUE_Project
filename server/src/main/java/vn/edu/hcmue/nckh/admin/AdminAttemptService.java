package vn.edu.hcmue.nckh.admin;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists admin login and MFA failure counters in independent REQUIRES_NEW transactions
 * so BusinessException responses never roll back brute-force counters.
 */
@Service
public class AdminAttemptService {

    private final JdbcTemplate jdbcTemplate;

    public AdminAttemptService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int recordFailedLogin(Long userId, int maxAttempts, int lockoutMinutes) {
        Integer attempts = jdbcTemplate.queryForObject(
                """
                UPDATE admin_credentials
                SET failed_login_attempts = failed_login_attempts + 1,
                    login_locked_until = CASE
                        WHEN failed_login_attempts + 1 >= ?
                        THEN clock_timestamp() + (? * interval '1 minute')
                        ELSE login_locked_until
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

    @Transactional(propagation = Propagation.REQUIRES_NEW)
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
                SET failed_attempts = failed_attempts + 1,
                    locked_until = CASE
                        WHEN failed_attempts + 1 >= ?
                        THEN clock_timestamp() + (? * interval '1 minute')
                        ELSE locked_until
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

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void resetFailedMfa(Long userId) {
        jdbcTemplate.update(
                """
                UPDATE admin_mfa_secrets
                SET failed_attempts = 0,
                    locked_until = NULL,
                    updated_at = clock_timestamp()
                WHERE user_id = ?
                """,
                userId
        );
    }
}
