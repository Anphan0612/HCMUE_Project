package vn.edu.hcmue.nckh.admin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.util.Locale;
import java.util.Optional;

/**
 * Provisions a dedicated ADMIN account strictly from server-side environment variables.
 * Fail-closed when blank; refuses to elevate existing STUDENT accounts or overwrite existing admin credentials/MFA.
 */
@Component
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);
    private static final int MIN_PASSWORD_LENGTH = 12;

    private final UserRepository userRepository;
    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final Environment environment;
    private final String mfaEncryptionKey;
    private final String mfaRecoveryHmacSecret;
    private final String bootstrapEmail;
    private final String bootstrapPassword;
    private final String bootstrapFullName;

    public AdminBootstrapRunner(
            UserRepository userRepository,
            JdbcTemplate jdbcTemplate,
            PasswordEncoder passwordEncoder,
            Environment environment,
            @Value("${app.mfa.encryption-key:}") String mfaEncryptionKey,
            @Value("${app.mfa.recovery-hmac-secret:}") String mfaRecoveryHmacSecret,
            @Value("${app.admin.bootstrap.email:}") String bootstrapEmail,
            @Value("${app.admin.bootstrap.password:}") String bootstrapPassword,
            @Value("${app.admin.bootstrap.full-name:Quản trị viên hệ thống}") String bootstrapFullName
    ) {
        this.userRepository = userRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.environment = environment;
        this.mfaEncryptionKey = mfaEncryptionKey == null ? "" : mfaEncryptionKey;
        this.mfaRecoveryHmacSecret = mfaRecoveryHmacSecret == null ? "" : mfaRecoveryHmacSecret;
        this.bootstrapEmail = bootstrapEmail == null ? "" : bootstrapEmail.trim();
        this.bootstrapPassword = bootstrapPassword == null ? "" : bootstrapPassword;
        this.bootstrapFullName = (bootstrapFullName == null || bootstrapFullName.isBlank())
                ? "Quản trị viên hệ thống"
                : bootstrapFullName.trim();
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        boolean hasEmail = !bootstrapEmail.isEmpty();
        boolean hasPassword = !bootstrapPassword.isEmpty();
        boolean hasExistingAdmins = hasExistingAdminSecurityRows();

        if (environment.acceptsProfiles(Profiles.of("staging", "prod"))
                && (hasEmail || hasPassword || hasExistingAdmins)
                && (mfaEncryptionKey.isBlank() || mfaRecoveryHmacSecret.isBlank())) {
            throw new IllegalStateException(
                    "APP_MFA_ENCRYPTION_KEY and APP_MFA_RECOVERY_HMAC_SECRET must be set when ADMIN accounts are provisioned or present in staging/prod"
            );
        }
        if (!hasEmail && !hasPassword) {
            return;
        }
        if (hasEmail != hasPassword) {
            throw new IllegalStateException(
                    "Both APP_ADMIN_BOOTSTRAP_EMAIL and APP_ADMIN_BOOTSTRAP_PASSWORD must be configured together"
            );
        }
        if (bootstrapPassword.isBlank() || bootstrapPassword.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalStateException(
                    "APP_ADMIN_BOOTSTRAP_PASSWORD must be at least " + MIN_PASSWORD_LENGTH + " non-whitespace characters"
            );
        }

        String normalizedEmail = bootstrapEmail.toLowerCase(Locale.ROOT);
        Optional<User> existingOpt = userRepository.findByEmail(normalizedEmail);
        User adminUser;

        if (existingOpt.isPresent()) {
            User existing = existingOpt.get();
            if (!"ADMIN".equalsIgnoreCase(existing.getRole())) {
                throw new IllegalStateException(
                        "Refusing to elevate existing non-ADMIN account via APP_ADMIN_BOOTSTRAP_EMAIL"
                );
            }
            adminUser = existing;
        } else {
            User newAdmin = new User();
            newAdmin.setEmail(normalizedEmail);
            newAdmin.setFullName(bootstrapFullName);
            newAdmin.setRole("ADMIN");
            newAdmin.setTrustLevel(2);
            newAdmin.setAccountStatus("ACTIVE");
            newAdmin.setProfileSelfDeclared(false);
            adminUser = userRepository.saveAndFlush(newAdmin);
        }

        Integer existingCredCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM admin_credentials WHERE user_id = ?",
                Integer.class,
                adminUser.getId()
        );
        if (existingCredCount == null || existingCredCount == 0) {
            String passwordHash = passwordEncoder.encode(bootstrapPassword);
            jdbcTemplate.update(
                    """
                    INSERT INTO admin_credentials (user_id, password_hash, failed_login_attempts, updated_at)
                    VALUES (?, ?, 0, clock_timestamp())
                    ON CONFLICT (user_id) DO NOTHING
                    """,
                    adminUser.getId(),
                    passwordHash
            );
            log.info("Provisioned bootstrap ADMIN account (id={})", adminUser.getId());
        }
    }

    private boolean hasExistingAdminSecurityRows() {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT (EXISTS (SELECT 1 FROM admin_credentials) OR EXISTS (SELECT 1 FROM admin_mfa_secrets))",
                Boolean.class
        );
        return Boolean.TRUE.equals(exists);
    }
}
