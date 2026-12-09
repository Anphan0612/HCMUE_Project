package vn.edu.hcmue.nckh.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import vn.edu.hcmue.nckh.auth.otp.OtpRepository;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.mail.MailService;
import vn.edu.hcmue.nckh.user.StudentEmailValidator;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Verifies that plaintext OTP codes and HMAC secrets never leak into application logs
 * across send, failed verification, and SMTP error paths.
 */
@ExtendWith(OutputCaptureExtension.class)
class OtpLogSafetyTest {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");
    private static final String TEST_HMAC_SECRET = "unit-test-only-otp-hmac-secret-never-log-me-987654";

    @Test
    void otpSendVerifyAndSmtpFailureNeverLogPlaintextOtpOrSecret(CapturedOutput output) {
        OtpRepository otpRepository = mock(OtpRepository.class);
        OtpAttemptService otpAttemptService = mock(OtpAttemptService.class);
        JavaMailSender mailSender = mock(JavaMailSender.class);
        StudentEmailValidator validator = new StudentEmailValidator("example.invalid");

        MailService mailService = new MailService(
                mailSender,
                "mailpit.invalid",
                "no-reply@example.invalid",
                false,
                ""
        );

        OtpService otpService = new OtpService(
                otpRepository,
                otpAttemptService,
                mailService,
                validator,
                TEST_HMAC_SECRET,
                5,
                3,
                60,
                5,
                15,
                20,
                200
        );

        when(otpAttemptService.createChallenge(
                anyString(), anyString(), anyString(), anyString(), anyString(),
                anyInt(), anyInt(), anyInt(), anyInt(), anyInt(), anyInt()
        )).thenReturn(OtpAttemptService.ChallengeCreationResult.created(101L, 202L));
        when(otpAttemptService.checkAndRecordVerifyRateLimit(anyString(), anyInt())).thenReturn(true);
        when(otpRepository.findTopByEmailAndPurposeAndVerifiedFalseAndInvalidatedAtIsNullOrderByCreatedAtDescIdDesc(
                anyString(), anyString()
        )).thenReturn(Optional.empty());

        // 1. Successful send
        otpService.generateAndSendOtp("logsafe@example.invalid", "203.0.113.10");

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        Matcher matcher = OTP_REGEX.matcher(captor.getValue().getText());
        assertThat(matcher.find()).isTrue();
        String dispatchedOtp = matcher.group(1);

        // 2. Failed verify attempt with captured OTP
        assertThrows(
                BusinessException.class,
                () -> otpService.verifyOtp("logsafe@example.invalid", dispatchedOtp, "203.0.113.10")
        );

        // 3. SMTP failure path
        doThrow(new MailSendException("Simulated SMTP outage")).when(mailSender).send(any(SimpleMailMessage.class));
        assertThrows(
                BusinessException.class,
                () -> otpService.generateAndSendOtp("logsafe@example.invalid", "203.0.113.10")
        );

        String logs = output.getAll();
        assertThat(logs).doesNotContain(dispatchedOtp);
        assertThat(logs).doesNotContain(TEST_HMAC_SECRET);
    }
}
