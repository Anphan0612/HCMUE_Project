package vn.edu.hcmue.nckh.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies that raw HCMUE_SESSION cookie tokens and session HMAC secrets
 * are never printed to application logs during session issuance, validation, or revocation.
 */
@ExtendWith(OutputCaptureExtension.class)
class SessionLogSafetyTest {

    private static final String TEST_SESSION_SECRET = "unit-test-session-hmac-secret-never-log-me-123456";

    @Test
    void sessionIssuanceValidationAndRevocationNeverLogRawTokenOrSecret(CapturedOutput output) {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        UserRepository userRepository = mock(UserRepository.class);

        SessionService sessionService = new SessionService(
                jdbcTemplate,
                userRepository,
                TEST_SESSION_SECRET,
                480,
                24
        );

        User student = new User("session-log@example.invalid", "Student", null, null, null, null);
        student.setId(77L);

        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(), any(), any(), any(), any(), any()))
                .thenReturn(10L);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), anyString()))
                .thenReturn(List.of());
        when(userRepository.findById(77L)).thenReturn(Optional.of(student));

        SessionService.IssuedSession issued = sessionService.createSession(
                student,
                "203.0.113.10",
                "Mozilla/5.0"
        );
        sessionService.authenticateAndTouch(issued.rawToken());
        sessionService.revokeByRawToken(issued.rawToken(), SessionService.REVOKE_REASON_LOGOUT);

        String logs = output.getAll();
        assertThat(issued.rawToken()).isNotBlank();
        assertThat(logs).doesNotContain(issued.rawToken());
        assertThat(logs).doesNotContain(TEST_SESSION_SECRET);
    }
}
