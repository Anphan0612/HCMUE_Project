package vn.edu.hcmue.nckh.admin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import vn.edu.hcmue.nckh.admin.dto.AdminMfaSetupResponse;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies that plaintext admin passwords, TOTP secrets, 6-digit TOTP codes,
 * and recovery codes are never emitted to application logs.
 */
@ExtendWith(OutputCaptureExtension.class)
class AdminLogSafetyTest {

    private static final String TEST_PASSWORD = "SuperSecretAdminPassword!2026";

    @Test
    void adminAuthAndMfaNeverLogSecretsPasswordsOrCodes(CapturedOutput output) {
        UserRepository userRepository = mock(UserRepository.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        AdminAttemptService attemptService = mock(AdminAttemptService.class);
        AuditLogService auditLogService = mock(AuditLogService.class);
        PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

        TotpCryptoService crypto = new TotpCryptoService(
                "HCMUE-NCKH",
                "log-safety-aes-key-never-log-me-0123456789",
                "log-safety-hmac-key-never-log-me-0123456789",
                "fallback-secret"
        );

        User admin = new User("admin-log@example.invalid", "Admin", null, null, null, null);
        admin.setId(99L);
        admin.setRole("ADMIN");
        admin.setAccountStatus("ACTIVE");

        String passwordHash = passwordEncoder.encode(TEST_PASSWORD);
        when(userRepository.findByEmail("admin-log@example.invalid")).thenReturn(Optional.of(admin));
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(99L)))
                .thenReturn(List.of());

        AdminAuthService authService = new AdminAuthService(
                userRepository, jdbcTemplate, passwordEncoder, attemptService, auditLogService, 5, 15
        );
        try {
            authService.authenticate("admin-log@example.invalid", TEST_PASSWORD, "203.0.113.5");
        } catch (RuntimeException ignored) {
            // Expected since credential row mock returns empty
        }

        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), eq(99L))).thenReturn(0);
        when(jdbcTemplate.update(anyString(), eq(99L), anyString())).thenReturn(1);
        AdminMfaService mfaService = new AdminMfaService(jdbcTemplate, crypto, attemptService, auditLogService, 5, 15);
        AdminMfaSetupResponse setup = mfaService.beginSetup(admin, "203.0.113.5");
        String liveCode = crypto.computeTotpCode(setup.base32Secret(), 1_700_000_000L / 30L);
        List<String> recoveryCodes = crypto.generateRecoveryCodes();

        String logs = output.getAll();
        assertThat(passwordHash).isNotBlank();
        assertThat(logs).doesNotContain(TEST_PASSWORD);
        assertThat(logs).doesNotContain(setup.base32Secret());
        assertThat(logs).doesNotContain(liveCode);
        for (String code : recoveryCodes) {
            assertThat(logs).doesNotContain(code);
        }
    }
}
