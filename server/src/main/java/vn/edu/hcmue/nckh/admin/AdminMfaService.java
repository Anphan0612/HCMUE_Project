package vn.edu.hcmue.nckh.admin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.admin.dto.AdminMfaSetupResponse;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.auth.SessionService;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.User;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Manages TOTP MFA enrollment, replay-safe verification, brute-force lockout,
 * single-use HMAC-hashed recovery codes, and atomic MFA session rotation for ADMIN accounts.
 * Never logs plaintext secrets, TOTP codes, or recovery codes.
 */
@Service
public class AdminMfaService {

    private static final int TOTP_SKEW_STEPS = 1;

    public record EnrollmentResult(List<String> recoveryCodes, SessionService.IssuedSession session) {}

    public record RecoveryResult(int remainingRecoveryCodes, SessionService.IssuedSession session) {}

    private record MfaSecretRow(
            String secretCiphertext,
            boolean enrolled,
            Long lastUsedTimeStep,
            boolean locked
    ) {}

    private final JdbcTemplate jdbcTemplate;
    private final TotpCryptoService totpCryptoService;
    private final AdminAttemptService adminAttemptService;
    private final AuditLogService auditLogService;
    private final SessionService sessionService;
    private final int maxFailedAttempts;
    private final int lockoutMinutes;

    public AdminMfaService(
            JdbcTemplate jdbcTemplate,
            TotpCryptoService totpCryptoService,
            AdminAttemptService adminAttemptService,
            AuditLogService auditLogService,
            SessionService sessionService,
            @Value("${app.mfa.max-failed-attempts:5}") int maxFailedAttempts,
            @Value("${app.mfa.lockout-minutes:15}") int lockoutMinutes
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.totpCryptoService = totpCryptoService;
        this.adminAttemptService = adminAttemptService;
        this.auditLogService = auditLogService;
        this.sessionService = sessionService;
        this.maxFailedAttempts = maxFailedAttempts;
        this.lockoutMinutes = lockoutMinutes;
    }

    @Transactional(readOnly = true)
    public boolean isEnrolled(Long userId) {
        if (userId == null) {
            return false;
        }
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM admin_mfa_secrets WHERE user_id = ? AND enrolled_at IS NOT NULL",
                Integer.class,
                userId
        );
        return count != null && count > 0;
    }

    @Transactional
    public AdminMfaSetupResponse beginSetup(User currentUser, String clientIp) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        Optional<MfaSecretRow> existing = loadSecretRow(admin.getId());
        if (existing.isPresent()) {
            MfaSecretRow row = existing.get();
            if (row.enrolled()) {
                throw new BusinessException(
                        "MFA/TOTP đã được kích hoạt cho tài khoản này.",
                        HttpStatus.CONFLICT,
                        "MFA_ALREADY_ENROLLED"
                );
            }
            assertNotLocked(row);
        }

        String base32Secret = totpCryptoService.generateBase32Secret();
        String ciphertext = totpCryptoService.encryptSecret(base32Secret, admin.getId());
        int updated = jdbcTemplate.update(
                """
                INSERT INTO admin_mfa_secrets (user_id, secret_ciphertext, enrolled_at, last_used_time_step, failed_attempts, locked_until, updated_at)
                VALUES (?, ?, NULL, NULL, 0, NULL, clock_timestamp())
                ON CONFLICT (user_id) DO UPDATE SET
                    secret_ciphertext = EXCLUDED.secret_ciphertext,
                    last_used_time_step = NULL,
                    failed_attempts = CASE
                        WHEN admin_mfa_secrets.locked_until IS NOT NULL AND admin_mfa_secrets.locked_until <= clock_timestamp()
                        THEN 0
                        ELSE admin_mfa_secrets.failed_attempts
                    END,
                    locked_until = NULL,
                    updated_at = clock_timestamp()
                WHERE admin_mfa_secrets.enrolled_at IS NULL
                  AND (admin_mfa_secrets.locked_until IS NULL OR admin_mfa_secrets.locked_until <= clock_timestamp())
                """,
                admin.getId(),
                ciphertext
        );
        if (updated == 0) {
            if (isEnrolled(admin.getId())) {
                throw new BusinessException(
                        "MFA/TOTP đã được kích hoạt cho tài khoản này.",
                        HttpStatus.CONFLICT,
                        "MFA_ALREADY_ENROLLED"
                );
            }
            throw new BusinessException(
                    "Xác thực MFA tạm thời bị khóa do nhập sai nhiều lần. Vui lòng thử lại sau.",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "MFA_LOCKED"
            );
        }

        String otpAuthUri = totpCryptoService.buildOtpAuthUri(admin.getEmail(), base32Secret);
        auditLogService.record("ADMIN_MFA_SETUP_STARTED", admin.getId(), admin.getId(), "pending_confirmation", clientIp, null);
        return new AdminMfaSetupResponse(base32Secret, otpAuthUri, totpCryptoService.getIssuer(), admin.getEmail());
    }

    @Transactional
    public EnrollmentResult confirmEnrollment(
            User currentUser,
            String totpCode,
            String priorRawToken,
            String clientIp,
            String userAgent
    ) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        MfaSecretRow row = loadSecretRow(admin.getId())
                .orElseThrow(() -> new BusinessException(
                        "Chưa khởi tạo thiết lập MFA. Vui lòng bắt đầu thiết lập trước.",
                        HttpStatus.BAD_REQUEST,
                        "MFA_NOT_INITIALIZED"
                ));

        if (row.enrolled()) {
            throw new BusinessException(
                    "MFA/TOTP đã được kích hoạt cho tài khoản này.",
                    HttpStatus.CONFLICT,
                    "MFA_ALREADY_ENROLLED"
            );
        }
        assertNotLocked(row);

        String secret = totpCryptoService.decryptSecret(row.secretCiphertext(), admin.getId());
        long nowEpoch = fetchDbEpochSeconds();
        OptionalLong matchedStep = totpCryptoService.verifyTotp(secret, totpCode, nowEpoch, TOTP_SKEW_STEPS);
        if (matchedStep.isEmpty()) {
            handleFailedMfa(admin.getId(), clientIp, "enroll_invalid_code", "INVALID_MFA_CODE", "Mã TOTP không hợp lệ.");
        }

        int updated = jdbcTemplate.update(
                """
                UPDATE admin_mfa_secrets
                SET enrolled_at = clock_timestamp(),
                    last_used_time_step = ?,
                    failed_attempts = 0,
                    locked_until = NULL,
                    updated_at = clock_timestamp()
                WHERE user_id = ?
                  AND enrolled_at IS NULL
                  AND (locked_until IS NULL OR locked_until <= clock_timestamp())
                """,
                matchedStep.getAsLong(),
                admin.getId()
        );
        if (updated == 0) {
            Optional<MfaSecretRow> latest = loadSecretRow(admin.getId());
            if (latest.isPresent() && latest.get().enrolled()) {
                throw new BusinessException(
                        "MFA/TOTP đã được kích hoạt cho tài khoản này.",
                        HttpStatus.CONFLICT,
                        "MFA_ALREADY_ENROLLED"
                );
            }
            throw new BusinessException(
                    "Xác thực MFA tạm thời bị khóa do nhập sai nhiều lần. Vui lòng thử lại sau.",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "MFA_LOCKED"
            );
        }

        List<String> recoveryCodes = replaceRecoveryCodes(admin.getId());
        auditLogService.record("ADMIN_MFA_ENROLLED", admin.getId(), admin.getId(), "totp_confirmed", clientIp, null);
        SessionService.IssuedSession session = sessionService.rotateSession(
                priorRawToken,
                admin,
                clientIp,
                userAgent,
                true,
                SessionService.REVOKE_REASON_ROTATED_ON_MFA
        );
        return new EnrollmentResult(recoveryCodes, session);
    }

    @Transactional
    public SessionService.IssuedSession verifyTotp(
            User currentUser,
            String totpCode,
            String priorRawToken,
            String clientIp,
            String userAgent
    ) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        verifyTotpOnly(admin, totpCode, clientIp);
        return sessionService.rotateSession(
                priorRawToken,
                admin,
                clientIp,
                userAgent,
                true,
                SessionService.REVOKE_REASON_ROTATED_ON_MFA
        );
    }

    @Transactional
    public RecoveryResult consumeRecoveryCode(
            User currentUser,
            String recoveryCode,
            String priorRawToken,
            String clientIp,
            String userAgent
    ) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        MfaSecretRow row = loadSecretRow(admin.getId())
                .filter(MfaSecretRow::enrolled)
                .orElseThrow(() -> new BusinessException(
                        "Tài khoản quản trị chưa kích hoạt MFA/TOTP.",
                        HttpStatus.BAD_REQUEST,
                        "MFA_NOT_ENROLLED"
                ));

        assertNotLocked(row);

        String normalized = totpCryptoService.normalizeRecoveryCode(recoveryCode);
        if (normalized.length() != 8) {
            handleFailedMfa(admin.getId(), clientIp, "recovery_invalid_format", "INVALID_RECOVERY_CODE", "Mã khôi phục không hợp lệ hoặc đã được sử dụng.");
        }

        String codeHash = totpCryptoService.hashRecoveryCode(admin.getId(), normalized);
        List<Long> consumedIds = jdbcTemplate.query(
                """
                UPDATE admin_recovery_codes
                SET used_at = clock_timestamp()
                WHERE user_id = ?
                  AND code_hash = ?
                  AND used_at IS NULL
                RETURNING id
                """,
                (rs, rowNum) -> rs.getLong("id"),
                admin.getId(),
                codeHash
        );
        if (consumedIds.isEmpty()) {
            handleFailedMfa(admin.getId(), clientIp, "recovery_invalid_or_used", "INVALID_RECOVERY_CODE", "Mã khôi phục không hợp lệ hoặc đã được sử dụng.");
        }

        // Inline atomic reset in the same transaction so a concurrent lockout rolls back code consumption
        int resetUpdated = jdbcTemplate.update(
                """
                UPDATE admin_mfa_secrets
                SET failed_attempts = 0,
                    locked_until = NULL,
                    updated_at = clock_timestamp()
                WHERE user_id = ?
                  AND enrolled_at IS NOT NULL
                  AND (locked_until IS NULL OR locked_until <= clock_timestamp())
                """,
                admin.getId()
        );
        if (resetUpdated == 0) {
            throw new BusinessException(
                    "Xác thực MFA tạm thời bị khóa do nhập sai nhiều lần. Vui lòng thử lại sau.",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "MFA_LOCKED"
            );
        }

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM admin_recovery_codes WHERE user_id = ? AND used_at IS NULL",
                Integer.class,
                admin.getId()
        );
        int remainingCount = remaining == null ? 0 : remaining;
        auditLogService.record(
                "ADMIN_MFA_RECOVERY_USED",
                admin.getId(),
                admin.getId(),
                "recovery_code_consumed",
                clientIp,
                "{\"remaining\":" + remainingCount + "}"
        );
        SessionService.IssuedSession session = sessionService.rotateSession(
                priorRawToken,
                admin,
                clientIp,
                userAgent,
                true,
                SessionService.REVOKE_REASON_ROTATED_ON_MFA
        );
        return new RecoveryResult(remainingCount, session);
    }

    @Transactional
    public List<String> regenerateRecoveryCodes(User currentUser, String totpCode, String clientIp) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        verifyTotpOnly(admin, totpCode, clientIp);
        List<String> newCodes = replaceRecoveryCodes(admin.getId());
        auditLogService.record("ADMIN_RECOVERY_REGENERATED", admin.getId(), admin.getId(), "recovery_codes_rotated", clientIp, null);
        return newCodes;
    }

    private void verifyTotpOnly(User admin, String totpCode, String clientIp) {
        MfaSecretRow row = loadSecretRow(admin.getId())
                .filter(MfaSecretRow::enrolled)
                .orElseThrow(() -> new BusinessException(
                        "Tài khoản quản trị chưa kích hoạt MFA/TOTP.",
                        HttpStatus.BAD_REQUEST,
                        "MFA_NOT_ENROLLED"
                ));

        assertNotLocked(row);

        String secret = totpCryptoService.decryptSecret(row.secretCiphertext(), admin.getId());
        long nowEpoch = fetchDbEpochSeconds();
        OptionalLong matchedStep = totpCryptoService.verifyTotp(secret, totpCode, nowEpoch, TOTP_SKEW_STEPS);
        if (matchedStep.isEmpty()) {
            handleFailedMfa(admin.getId(), clientIp, "verify_invalid_code", "INVALID_MFA_CODE", "Mã TOTP không hợp lệ.");
        }

        long step = matchedStep.getAsLong();
        int updated = jdbcTemplate.update(
                """
                UPDATE admin_mfa_secrets
                SET last_used_time_step = ?,
                    failed_attempts = 0,
                    locked_until = NULL,
                    updated_at = clock_timestamp()
                WHERE user_id = ?
                  AND enrolled_at IS NOT NULL
                  AND (locked_until IS NULL OR locked_until <= clock_timestamp())
                  AND (last_used_time_step IS NULL OR last_used_time_step < ?)
                """,
                step,
                admin.getId(),
                step
        );
        if (updated == 0) {
            Optional<MfaSecretRow> latest = loadSecretRow(admin.getId());
            if (latest.isPresent() && latest.get().locked()) {
                throw new BusinessException(
                        "Xác thực MFA tạm thời bị khóa do nhập sai nhiều lần. Vui lòng thử lại sau.",
                        HttpStatus.TOO_MANY_REQUESTS,
                        "MFA_LOCKED"
                );
            }
            handleFailedMfa(
                    admin.getId(),
                    clientIp,
                    "verify_replayed_code",
                    "MFA_CODE_REPLAYED",
                    "Mã TOTP này đã được sử dụng. Vui lòng chờ mã tiếp theo."
            );
        }

        auditLogService.record("ADMIN_MFA_VERIFIED", admin.getId(), admin.getId(), "totp_verified", clientIp, null);
    }

    private List<String> replaceRecoveryCodes(Long userId) {
        jdbcTemplate.update("DELETE FROM admin_recovery_codes WHERE user_id = ?", userId);
        List<String> codes = totpCryptoService.generateRecoveryCodes();
        for (String code : codes) {
            String codeHash = totpCryptoService.hashRecoveryCode(userId, code);
            jdbcTemplate.update(
                    """
                    INSERT INTO admin_recovery_codes (user_id, code_hash, created_at)
                    VALUES (?, ?, clock_timestamp())
                    """,
                    userId,
                    codeHash
            );
        }
        return codes;
    }

    private Optional<MfaSecretRow> loadSecretRow(Long userId) {
        List<MfaSecretRow> rows = jdbcTemplate.query(
                """
                SELECT secret_ciphertext,
                       (enrolled_at IS NOT NULL) AS enrolled,
                       last_used_time_step,
                       (locked_until IS NOT NULL AND locked_until > clock_timestamp()) AS locked
                FROM admin_mfa_secrets
                WHERE user_id = ?
                """,
                (rs, rowNum) -> {
                    long stepVal = rs.getLong("last_used_time_step");
                    Long step = rs.wasNull() ? null : stepVal;
                    return new MfaSecretRow(
                            rs.getString("secret_ciphertext"),
                            rs.getBoolean("enrolled"),
                            step,
                            rs.getBoolean("locked")
                    );
                },
                userId
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    private void assertNotLocked(MfaSecretRow row) {
        if (row.locked()) {
            throw new BusinessException(
                    "Xác thực MFA tạm thời bị khóa do nhập sai nhiều lần. Vui lòng thử lại sau.",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "MFA_LOCKED"
            );
        }
    }

    private void handleFailedMfa(Long userId, String clientIp, String auditReason, String errorCode, String errorMsg) {
        int attempts = adminAttemptService.recordFailedMfa(userId, maxFailedAttempts, lockoutMinutes);
        auditLogService.recordDetached("ADMIN_MFA_FAILED", userId, userId, auditReason, clientIp, null);
        if (attempts >= maxFailedAttempts) {
            throw new BusinessException(
                    "Xác thực MFA tạm thời bị khóa do nhập sai nhiều lần. Vui lòng thử lại sau.",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "MFA_LOCKED"
            );
        }
        throw new BusinessException(errorMsg, HttpStatus.UNAUTHORIZED, errorCode);
    }

    private long fetchDbEpochSeconds() {
        Long epoch = jdbcTemplate.queryForObject("SELECT EXTRACT(EPOCH FROM clock_timestamp())::bigint", Long.class);
        if (epoch == null) {
            throw new IllegalStateException("Unable to read database server timestamp");
        }
        return epoch;
    }
}
