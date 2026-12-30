package vn.edu.hcmue.nckh.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Manages server-backed opaque sessions in PostgreSQL auth_sessions.
 * Stores only server-keyed HMAC-SHA256 hashes (never raw cookie values) and evaluates
 * all idle/max lifetimes strictly against PostgreSQL clock_timestamp().
 */
@Service
public class SessionService {

    public static final String REVOKE_REASON_LOGOUT = "LOGOUT";
    public static final String REVOKE_REASON_ACCOUNT_LOCKED = "ACCOUNT_LOCKED";
    public static final String REVOKE_REASON_ROTATED_ON_LOGIN = "ROTATED_ON_LOGIN";
    public static final String REVOKE_REASON_ROTATED_ON_MFA = "ROTATED_ON_MFA";

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final int TOKEN_BYTES = 32;
    private static final int MAX_USER_AGENT_LENGTH = 255;

    public record IssuedSession(Long sessionId, String rawToken) {}

    public enum ValidationStatus {
        VALID,
        INVALID,
        ACCOUNT_LOCKED
    }

    public record SessionValidationResult(
            ValidationStatus status,
            User user,
            boolean cookieRefreshed,
            boolean mfaVerified
    ) {
        public static SessionValidationResult valid(User user, boolean cookieRefreshed) {
            return new SessionValidationResult(ValidationStatus.VALID, user, cookieRefreshed, false);
        }

        public static SessionValidationResult valid(User user, boolean cookieRefreshed, boolean mfaVerified) {
            return new SessionValidationResult(ValidationStatus.VALID, user, cookieRefreshed, mfaVerified);
        }

        public static SessionValidationResult invalid() {
            return new SessionValidationResult(ValidationStatus.INVALID, null, false, false);
        }

        public static SessionValidationResult accountLocked() {
            return new SessionValidationResult(ValidationStatus.ACCOUNT_LOCKED, null, false, false);
        }
    }

    private record SessionRow(
            Long id,
            Long userId,
            boolean revoked,
            String revokeReason,
            boolean notExpired,
            boolean needsTouch,
            boolean mfaVerified
    ) {}

    private final JdbcTemplate jdbcTemplate;
    private final UserRepository userRepository;
    private final SecureRandom secureRandom = new SecureRandom();
    private final byte[] hmacKeyBytes;
    private final int idleMinutes;
    private final int maxHours;

    public SessionService(
            JdbcTemplate jdbcTemplate,
            UserRepository userRepository,
            @Value("${app.auth.session-hmac-secret:${app.jwt.secret}}") String sessionHmacSecret,
            @Value("${app.auth.session-idle-minutes:480}") int idleMinutes,
            @Value("${app.auth.session-max-hours:24}") int maxHours
    ) {
        if (sessionHmacSecret == null || sessionHmacSecret.isBlank()) {
            throw new IllegalStateException("Session HMAC secret must be configured");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.userRepository = userRepository;
        this.hmacKeyBytes = sessionHmacSecret.getBytes(StandardCharsets.UTF_8);
        this.idleMinutes = idleMinutes;
        this.maxHours = maxHours;
    }

    String computeTokenHash(String rawToken) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(hmacKeyBytes, HMAC_ALGORITHM));
            String payload = "HCMUE-SESSION-V1|" + rawToken;
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Unable to compute session token HMAC", ex);
        }
    }

    @Transactional
    public IssuedSession createSession(User user, String clientIp, String userAgent) {
        return createSession(user, clientIp, userAgent, false);
    }

    @Transactional
    public IssuedSession createSession(User user, String clientIp, String userAgent, boolean mfaVerified) {
        byte[] randomBytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(randomBytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String tokenHash = computeTokenHash(rawToken);
        String safeIp = (clientIp == null || clientIp.isBlank()) ? ClientIpResolver.UNKNOWN_IP : clientIp;
        String safeUserAgent = truncate(userAgent, MAX_USER_AGENT_LENGTH);

        String sql = mfaVerified
                ? """
                INSERT INTO auth_sessions (
                    user_id, token_hash, client_ip, user_agent,
                    created_at, last_accessed_at, expires_at, max_expires_at, mfa_verified_at
                )
                VALUES (
                    ?, ?, ?, ?,
                    clock_timestamp(),
                    clock_timestamp(),
                    clock_timestamp() + (? * interval '1 minute'),
                    clock_timestamp() + (? * interval '1 hour'),
                    clock_timestamp()
                )
                RETURNING id
                """
                : """
                INSERT INTO auth_sessions (
                    user_id, token_hash, client_ip, user_agent,
                    created_at, last_accessed_at, expires_at, max_expires_at, mfa_verified_at
                )
                VALUES (
                    ?, ?, ?, ?,
                    clock_timestamp(),
                    clock_timestamp(),
                    clock_timestamp() + (? * interval '1 minute'),
                    clock_timestamp() + (? * interval '1 hour'),
                    NULL
                )
                RETURNING id
                """;

        Long sessionId = jdbcTemplate.queryForObject(
                sql,
                Long.class,
                user.getId(),
                tokenHash,
                safeIp,
                safeUserAgent,
                idleMinutes,
                maxHours
        );

        return new IssuedSession(sessionId, rawToken);
    }

    @Transactional
    public SessionValidationResult authenticateAndTouch(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return SessionValidationResult.invalid();
        }
        String tokenHash = computeTokenHash(rawToken);

        List<SessionRow> rows = jdbcTemplate.query(
                """
                SELECT id,
                       user_id,
                       revoked_at,
                       revoke_reason,
                       (expires_at > clock_timestamp() AND max_expires_at > clock_timestamp()) AS not_expired,
                       (last_accessed_at < clock_timestamp() - interval '60 seconds') AS needs_touch,
                       (mfa_verified_at IS NOT NULL) AS mfa_verified
                FROM auth_sessions
                WHERE token_hash = ?
                """,
                (rs, rowNum) -> {
                    Timestamp revokedAt = rs.getTimestamp("revoked_at");
                    return new SessionRow(
                            rs.getLong("id"),
                            rs.getLong("user_id"),
                            revokedAt != null,
                            rs.getString("revoke_reason"),
                            rs.getBoolean("not_expired"),
                            rs.getBoolean("needs_touch"),
                            rs.getBoolean("mfa_verified")
                    );
                },
                tokenHash
        );

        if (rows.isEmpty()) {
            return SessionValidationResult.invalid();
        }

        SessionRow row = rows.getFirst();
        if (row.revoked()) {
            if (REVOKE_REASON_ACCOUNT_LOCKED.equals(row.revokeReason())) {
                return SessionValidationResult.accountLocked();
            }
            return SessionValidationResult.invalid();
        }

        if (!row.notExpired()) {
            return SessionValidationResult.invalid();
        }

        Optional<User> userOpt = userRepository.findById(row.userId());
        if (userOpt.isEmpty()) {
            revokeById(row.id(), "USER_MISSING");
            return SessionValidationResult.invalid();
        }

        User user = userOpt.get();
        if (!user.isAccountActive()) {
            revokeById(row.id(), REVOKE_REASON_ACCOUNT_LOCKED);
            return SessionValidationResult.accountLocked();
        }

        boolean refreshed = false;
        if (row.needsTouch()) {
            int updated = jdbcTemplate.update(
                    """
                    UPDATE auth_sessions
                    SET last_accessed_at = clock_timestamp(),
                        expires_at = LEAST(max_expires_at, clock_timestamp() + (? * interval '1 minute'))
                    WHERE id = ?
                      AND revoked_at IS NULL
                      AND last_accessed_at < clock_timestamp() - interval '60 seconds'
                    """,
                    idleMinutes,
                    row.id()
            );
            refreshed = updated > 0;
        }

        return SessionValidationResult.valid(user, refreshed, row.mfaVerified());
    }

    @Transactional
    public IssuedSession rotateSession(
            String priorRawToken,
            User user,
            String clientIp,
            String userAgent,
            boolean mfaVerified,
            String revokeReason
    ) {
        if (priorRawToken != null && !priorRawToken.isBlank()) {
            revokeByRawToken(priorRawToken, revokeReason);
        }
        return createSession(user, clientIp, userAgent, mfaVerified);
    }

    @Transactional
    public void revokeByRawToken(String rawToken, String reason) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        String tokenHash = computeTokenHash(rawToken);
        jdbcTemplate.update(
                """
                UPDATE auth_sessions
                SET revoked_at = clock_timestamp(),
                    revoke_reason = ?
                WHERE token_hash = ?
                  AND revoked_at IS NULL
                """,
                reason,
                tokenHash
        );
    }

    @Transactional
    public int revokeAllForUser(Long userId, String reason) {
        if (userId == null) {
            return 0;
        }
        return jdbcTemplate.update(
                """
                UPDATE auth_sessions
                SET revoked_at = clock_timestamp(),
                    revoke_reason = ?
                WHERE user_id = ?
                  AND revoked_at IS NULL
                """,
                reason,
                userId
        );
    }

    private void revokeById(Long sessionId, String reason) {
        jdbcTemplate.update(
                """
                UPDATE auth_sessions
                SET revoked_at = clock_timestamp(),
                    revoke_reason = ?
                WHERE id = ?
                  AND revoked_at IS NULL
                """,
                reason,
                sessionId
        );
    }

    private String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
