package vn.edu.hcmue.nckh.admin;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for AdminBootstrapRunner security invariants (fail-closed provisioning,
 * whitespace rejection, dedicated MFA keys in staging/prod, and idempotency).
 */
class AdminBootstrapRunnerTest {

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    private MockEnvironment envWithProfile(String profile) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profile);
        return env;
    }

    @Test
    void blankBootstrapWithoutExistingAdminsInStagingIsNoOp() {
        UserRepository userRepo = mock(UserRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(false);

        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                userRepo, jdbc, passwordEncoder, envWithProfile("staging"), "", "", "", "", ""
        );
        runner.run(new DefaultApplicationArguments());

        verify(userRepo, never()).saveAndFlush(any());
    }

    @Test
    void halfConfiguredBootstrapFailsClosed() {
        UserRepository userRepo = mock(UserRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(false);

        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                userRepo, jdbc, passwordEncoder, envWithProfile("dev"), "", "", "admin@example.invalid", "", ""
        );
        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("together");
    }

    @Test
    void shortOrWhitespaceOnlyPasswordIsRejected() {
        UserRepository userRepo = mock(UserRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(false);

        AdminBootstrapRunner shortPwRunner = new AdminBootstrapRunner(
                userRepo, jdbc, passwordEncoder, envWithProfile("dev"), "", "", "admin@example.invalid", "short123", ""
        );
        assertThatThrownBy(() -> shortPwRunner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("12");

        AdminBootstrapRunner spacesPwRunner = new AdminBootstrapRunner(
                userRepo, jdbc, passwordEncoder, envWithProfile("dev"), "", "", "admin@example.invalid", "            ", ""
        );
        assertThatThrownBy(() -> spacesPwRunner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("non-whitespace");
    }

    @Test
    void refusesToElevateExistingStudentAccount() {
        UserRepository userRepo = mock(UserRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(false);

        User student = new User("student@example.invalid", "Student", null, null, null, null);
        student.setId(5L);
        student.setRole("STUDENT");
        when(userRepo.findByEmail("student@example.invalid")).thenReturn(Optional.of(student));

        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                userRepo, jdbc, passwordEncoder, envWithProfile("dev"), "", "",
                "student@example.invalid", "ValidPassword#2026!", ""
        );
        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("non-ADMIN");
    }

    @Test
    void stagingWithBootstrapAndBlankMfaKeysFailsClosed() {
        UserRepository userRepo = mock(UserRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(false);

        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                userRepo, jdbc, passwordEncoder, envWithProfile("staging"), "", "",
                "admin@example.invalid", "ValidPassword#2026!", ""
        );
        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_MFA_ENCRYPTION_KEY");
    }

    @Test
    void stagingWithExistingAdminRowsAndBlankMfaKeysFailsClosed() {
        UserRepository userRepo = mock(UserRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(true);

        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                userRepo, jdbc, passwordEncoder, envWithProfile("staging"), "", "", "", "", ""
        );
        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_MFA_ENCRYPTION_KEY");
    }

    @Test
    void existingAdminWithCredentialsIsIdempotentAndDoesNotOverwrite() {
        UserRepository userRepo = mock(UserRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(true);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(10L))).thenReturn(1);

        User admin = new User("admin@example.invalid", "Admin", null, null, null, null);
        admin.setId(10L);
        admin.setRole("ADMIN");
        when(userRepo.findByEmail("admin@example.invalid")).thenReturn(Optional.of(admin));

        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                userRepo, jdbc, passwordEncoder, envWithProfile("staging"),
                "enc-key-configured", "hmac-key-configured",
                "admin@example.invalid", "ValidPassword#2026!", ""
        );
        runner.run(new DefaultApplicationArguments());

        verify(userRepo, never()).saveAndFlush(any());
        verify(jdbc, never()).update(anyString(), eq(10L), anyString());
    }
}
