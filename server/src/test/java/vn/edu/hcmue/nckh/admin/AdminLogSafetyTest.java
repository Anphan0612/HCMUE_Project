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
import vn.edu.hcmue.nckh.auth.SessionService;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.sql.ResultSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies that plaintext admin passwords, TOTP secrets, 6-digit TOTP codes,
 * and recovery codes are never emitted to application logs across every auth & MFA path.
 */
@ExtendWith(OutputCaptureExtension.class)
class AdminLogSafetyTest {

    private static final String TEST_PASSWORD = "SuperSecretAdminPassword!2026";
    private static final String WRONG_PASSWORD = "WrongAttemptPassword!2026";

    @Test
    void adminAuthAndMfaNeverLogSecretsPasswordsOrCodes(CapturedOutput output) throws Exception {
        UserRepository userRepository = mock(UserRepository.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        AdminAttemptService attemptService = mock(AdminAttemptService.class);
        AuditLogService auditLogService = mock(AuditLogService.class);
        SessionService sessionService = mock(SessionService.class);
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
        when(attemptService.checkAndRecordAdminLoginIpRateLimit(anyString(), anyInt())).thenReturn(true);
        when(attemptService.recordFailedLogin(eq(99L), anyInt(), anyInt())).thenReturn(1);
        when(attemptService.recordFailedMfa(eq(99L), anyInt(), anyInt())).thenReturn(1);
        when(sessionService.rotateSession(any(), eq(admin), anyString(), any(), eq(true), anyString()))
                .thenReturn(new SessionService.IssuedSession(1L, "opaque-session-token-for-unit-test"));

        AtomicReference<String> storedCiphertext = new AtomicReference<>();
        AtomicBoolean enrolled = new AtomicBoolean(false);
        AtomicLong dbEpoch = new AtomicLong(1_700_000_000L);
        AtomicLong lastUsedStep = new AtomicLong(-1L);
        AtomicBoolean replayNextUpdate = new AtomicBoolean(false);

        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class)))
                .thenAnswer(inv -> dbEpoch.get());
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), eq(99L)))
                .thenReturn(7);

        // Stub RowMapper queries for admin_credentials and admin_mfa_secrets
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(99L))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            @SuppressWarnings("unchecked")
            RowMapper<Object> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            if (sql.contains("admin_credentials")) {
                when(rs.getLong("user_id")).thenReturn(99L);
                when(rs.getString("password_hash")).thenReturn(passwordHash);
                when(rs.getBoolean("login_locked")).thenReturn(false);
                return List.of(mapper.mapRow(rs, 0));
            }
            if (sql.contains("admin_mfa_secrets")) {
                if (storedCiphertext.get() == null) {
                    return List.of();
                }
                when(rs.getString("secret_ciphertext")).thenReturn(storedCiphertext.get());
                when(rs.getBoolean("enrolled")).thenReturn(enrolled.get());
                long step = lastUsedStep.get();
                when(rs.getLong("last_used_time_step")).thenReturn(step < 0 ? 0L : step);
                when(rs.wasNull()).thenReturn(step < 0);
                when(rs.getBoolean("locked")).thenReturn(false);
                return List.of(mapper.mapRow(rs, 0));
            }
            return List.of();
        });

        // Stub recovery code atomic consumption query
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(99L), anyString())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            RowMapper<Object> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getLong("id")).thenReturn(501L);
            return List.of(mapper.mapRow(rs, 0));
        });

        // Stub single-arg updates (DELETE recovery codes, inline reset on admin_mfa_secrets)
        when(jdbcTemplate.update(anyString(), eq(99L))).thenReturn(1);

        // Stub beginSetup INSERT and replaceRecoveryCodes INSERT
        when(jdbcTemplate.update(anyString(), eq(99L), anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("admin_mfa_secrets")) {
                storedCiphertext.set(inv.getArgument(2));
            }
            return 1;
        });

        // Stub confirmEnrollment UPDATE (matchedStep, userId)
        when(jdbcTemplate.update(anyString(), anyLong(), eq(99L))).thenAnswer(inv -> {
            enrolled.set(true);
            lastUsedStep.set(inv.getArgument(1));
            return 1;
        });

        // Stub verifyTotpOnly UPDATE (step, userId, step)
        when(jdbcTemplate.update(anyString(), anyLong(), eq(99L), anyLong())).thenAnswer(inv -> {
            if (replayNextUpdate.get()) {
                return 0;
            }
            lastUsedStep.set(inv.getArgument(1));
            return 1;
        });

        AdminAuthService authService = new AdminAuthService(
                userRepository, jdbcTemplate, passwordEncoder, attemptService, auditLogService, 5, 15, 20
        );
        // 1. Wrong password path
        assertThatThrownBy(() -> authService.authenticate("admin-log@example.invalid", WRONG_PASSWORD, "203.0.113.5"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("không hợp lệ");
        // 2. Correct password path
        User authenticated = authService.authenticate("admin-log@example.invalid", TEST_PASSWORD, "203.0.113.5");
        assertThat(authenticated.getId()).isEqualTo(99L);

        AdminMfaService mfaService = new AdminMfaService(
                jdbcTemplate, crypto, attemptService, auditLogService, sessionService, 5, 15
        );
        // 3. Setup path
        AdminMfaSetupResponse setup = mfaService.beginSetup(admin, "203.0.113.5");
        String liveCode = crypto.computeTotpCode(setup.base32Secret(), Math.floorDiv(dbEpoch.get(), 30L));

        // 4. Confirm enrollment path
        AdminMfaService.EnrollmentResult enrollResult = mfaService.confirmEnrollment(
                admin, liveCode, "prior-token", "203.0.113.5", "JUnit"
        );
        List<String> initialRecoveryCodes = enrollResult.recoveryCodes();
        assertThat(initialRecoveryCodes).hasSize(8);

        // 5. Invalid TOTP path
        String wrongTotp = "000000".equals(liveCode) ? "111111" : "000000";
        assertThatThrownBy(() -> mfaService.verifyTotp(admin, wrongTotp, "prior-token", "203.0.113.5", "JUnit"))
                .isInstanceOf(BusinessException.class);

        // 6. Replay TOTP path
        replayNextUpdate.set(true);
        assertThatThrownBy(() -> mfaService.verifyTotp(admin, liveCode, "prior-token", "203.0.113.5", "JUnit"))
                .isInstanceOf(BusinessException.class);

        // 7. Valid TOTP path (next window)
        replayNextUpdate.set(false);
        dbEpoch.addAndGet(30L);
        String nextLiveCode = crypto.computeTotpCode(setup.base32Secret(), Math.floorDiv(dbEpoch.get(), 30L));
        mfaService.verifyTotp(admin, nextLiveCode, "prior-token", "203.0.113.5", "JUnit");

        // 8. Consume recovery code path
        AdminMfaService.RecoveryResult recoveryResult = mfaService.consumeRecoveryCode(
                admin, initialRecoveryCodes.getFirst(), "prior-token", "203.0.113.5", "JUnit"
        );
        assertThat(recoveryResult.remainingRecoveryCodes()).isEqualTo(7);

        // 9. Regenerate recovery codes path
        dbEpoch.addAndGet(30L);
        String thirdLiveCode = crypto.computeTotpCode(setup.base32Secret(), Math.floorDiv(dbEpoch.get(), 30L));
        List<String> regeneratedCodes = mfaService.regenerateRecoveryCodes(admin, thirdLiveCode, "203.0.113.5");
        assertThat(regeneratedCodes).hasSize(8);

        String logs = output.getAll();
        assertThat(logs).doesNotContain(TEST_PASSWORD);
        assertThat(logs).doesNotContain(WRONG_PASSWORD);
        assertThat(logs).doesNotContain(setup.base32Secret());
        assertThat(logs).doesNotContain(liveCode);
        assertThat(logs).doesNotContain(wrongTotp);
        assertThat(logs).doesNotContain(nextLiveCode);
        assertThat(logs).doesNotContain(thirdLiveCode);
        for (String code : initialRecoveryCodes) {
            assertThat(logs).doesNotContain(code);
        }
        for (String code : regeneratedCodes) {
            assertThat(logs).doesNotContain(code);
        }
    }
}
