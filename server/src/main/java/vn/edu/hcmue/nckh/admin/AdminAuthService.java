package vn.edu.hcmue.nckh.admin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Password verification service for dedicated ADMIN accounts.
 * Always issues MFA-pending sessions; caller must pass TOTP/recovery verification before gaining ROLE_ADMIN.
 */
@Service
public class AdminAuthService {

    private static final String INVALID_CREDS_CODE = "INVALID_ADMIN_CREDENTIALS";
    private static final String INVALID_CREDS_MSG = "Thông tin đăng nhập quản trị không hợp lệ.";

    private record CredentialRow(Long userId, String passwordHash, boolean loginLocked) {}

    private final UserRepository userRepository;
    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final AdminAttemptService adminAttemptService;
    private final AuditLogService auditLogService;
    private final String dummyBcryptHash;
    private final int maxFailedAttempts;
    private final int lockoutMinutes;
    private final int ipLoginLimit15m;

    public AdminAuthService(
            UserRepository userRepository,
            JdbcTemplate jdbcTemplate,
            PasswordEncoder passwordEncoder,
            AdminAttemptService adminAttemptService,
            AuditLogService auditLogService,
            @Value("${app.admin.login-max-failed-attempts:5}") int maxFailedAttempts,
            @Value("${app.admin.login-lockout-minutes:15}") int lockoutMinutes,
            @Value("${app.admin.login-ip-limit-15m:20}") int ipLoginLimit15m
    ) {
        this.userRepository = userRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.adminAttemptService = adminAttemptService;
        this.auditLogService = auditLogService;
        this.dummyBcryptHash = passwordEncoder.encode("hcmue-dummy-timing-guard-not-a-credential");
        this.maxFailedAttempts = maxFailedAttempts;
        this.lockoutMinutes = lockoutMinutes;
        this.ipLoginLimit15m = ipLoginLimit15m;
    }

    @Transactional
    public User authenticate(String rawEmail, String rawPassword, String clientIp) {
        String normalizedEmail = rawEmail == null ? "" : rawEmail.trim().toLowerCase(Locale.ROOT);
        String password = rawPassword == null ? "" : rawPassword;

        if (!adminAttemptService.checkAndRecordAdminLoginIpRateLimit(clientIp, ipLoginLimit15m)) {
            passwordEncoder.matches(password, dummyBcryptHash);
            throw new BusinessException(
                    "Quá nhiều lần đăng nhập quản trị từ địa chỉ IP này. Vui lòng thử lại sau.",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "ADMIN_LOGIN_RATE_LIMITED"
            );
        }

        Optional<User> userOpt = userRepository.findByEmail(normalizedEmail);
        if (userOpt.isEmpty() || !"ADMIN".equalsIgnoreCase(userOpt.get().getRole())) {
            passwordEncoder.matches(password, dummyBcryptHash);
            auditLogService.recordDetached(
                    "ADMIN_LOGIN_FAILED",
                    null,
                    userOpt.map(User::getId).orElse(null),
                    "unknown_or_non_admin",
                    clientIp,
                    null
            );
            throw new BusinessException(INVALID_CREDS_MSG, HttpStatus.UNAUTHORIZED, INVALID_CREDS_CODE);
        }

        User admin = userOpt.get();
        List<CredentialRow> creds = jdbcTemplate.query(
                """
                SELECT user_id,
                       password_hash,
                       (login_locked_until IS NOT NULL AND login_locked_until > clock_timestamp()) AS login_locked
                FROM admin_credentials
                WHERE user_id = ?
                """,
                (rs, rowNum) -> new CredentialRow(
                        rs.getLong("user_id"),
                        rs.getString("password_hash"),
                        rs.getBoolean("login_locked")
                ),
                admin.getId()
        );

        if (creds.isEmpty()) {
            passwordEncoder.matches(password, dummyBcryptHash);
            auditLogService.recordDetached("ADMIN_LOGIN_FAILED", admin.getId(), admin.getId(), "missing_credential", clientIp, null);
            throw new BusinessException(INVALID_CREDS_MSG, HttpStatus.UNAUTHORIZED, INVALID_CREDS_CODE);
        }

        CredentialRow cred = creds.getFirst();
        if (cred.loginLocked()) {
            passwordEncoder.matches(password, dummyBcryptHash);
            auditLogService.recordDetached("ADMIN_LOGIN_FAILED", admin.getId(), admin.getId(), "rate_limited", clientIp, null);
            throw new BusinessException(
                    "Tài khoản quản trị tạm thời bị giới hạn đăng nhập do nhập sai nhiều lần. Vui lòng thử lại sau.",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "ADMIN_LOGIN_RATE_LIMITED"
            );
        }

        if (!passwordEncoder.matches(password, cred.passwordHash())) {
            int attempts = adminAttemptService.recordFailedLogin(admin.getId(), maxFailedAttempts, lockoutMinutes);
            auditLogService.recordDetached("ADMIN_LOGIN_FAILED", admin.getId(), admin.getId(), "bad_password", clientIp, null);
            if (attempts >= maxFailedAttempts) {
                throw new BusinessException(
                        "Tài khoản quản trị tạm thời bị giới hạn đăng nhập do nhập sai nhiều lần. Vui lòng thử lại sau.",
                        HttpStatus.TOO_MANY_REQUESTS,
                        "ADMIN_LOGIN_RATE_LIMITED"
                );
            }
            throw new BusinessException(INVALID_CREDS_MSG, HttpStatus.UNAUTHORIZED, INVALID_CREDS_CODE);
        }

        if (!admin.isAccountActive()) {
            auditLogService.recordDetached("ADMIN_LOGIN_FAILED", admin.getId(), admin.getId(), "account_locked", clientIp, null);
            throw new BusinessException(
                    "Tài khoản hiện đang tạm khóa. Vui lòng liên hệ quản trị viên.",
                    HttpStatus.FORBIDDEN,
                    "ACCOUNT_LOCKED"
            );
        }

        adminAttemptService.resetFailedLogins(admin.getId());
        auditLogService.record("ADMIN_LOGIN_SUCCESS", admin.getId(), admin.getId(), "password_verified_mfa_pending", clientIp, null);
        return admin;
    }
}
