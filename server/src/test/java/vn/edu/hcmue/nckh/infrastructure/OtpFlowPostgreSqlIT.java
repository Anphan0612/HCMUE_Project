package vn.edu.hcmue.nckh.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.hcmue.nckh.auth.OtpService;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S1-05 PostgreSQL integration tests using @example.invalid with mocked JavaMailSender.
 * Never sends real emails or uses @student.hcmue.edu.vn addresses.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.auth.allowed-email-domains=example.invalid",
        "spring.mail.host=mailpit.invalid",
        "app.mail.allowlist-enabled=false"
})
class OtpFlowPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OtpService otpService;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private JavaMailSender mailSender;

    @BeforeEach
    void cleanAuthTables() {
        reset(mailSender);
        jdbc.update("DELETE FROM otps");
        jdbc.update("DELETE FROM users WHERE email LIKE '%@example.invalid'");
    }

    private String sendOtpAndCaptureCode(String rawEmail) throws Exception {
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        mvc.perform(post("/api/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + rawEmail + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.expiresInSeconds").value(300));

        verify(mailSender, atLeastOnce()).send(captor.capture());
        SimpleMailMessage lastMessage = captor.getValue();
        Matcher matcher = OTP_REGEX.matcher(lastMessage.getText());
        assertThat(matcher.find()).as("Captured 6-digit OTP from dispatched email").isTrue();
        return matcher.group(1);
    }

    @Test
    void fullOtpFlowIssuesJwtVerifiesMeAndDoesNotInferProfileFields() throws Exception {
        String otp = sendOtpAndCaptureCode("Alice.Student@EXAMPLE.INVALID");

        // Verify DB stores keyed HMAC, not plaintext or unsalted SHA-256
        String storedHash = jdbc.queryForObject(
                "SELECT otp_hash FROM otps WHERE email = 'alice.student@example.invalid'",
                String.class
        );
        String plainSha256 = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(otp.getBytes(StandardCharsets.UTF_8))
        );
        assertThat(storedHash).isNotEqualTo(otp).isNotEqualTo(plainSha256).hasSize(64);

        MvcResult verifyResult = mvc.perform(post("/api/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ALICE.STUDENT@example.invalid\",\"otpCode\":\"" + otp + "\",\"fullName\":\"Alice Nguyen\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.email").value("alice.student@example.invalid"))
                .andExpect(jsonPath("$.data.fullName").value("Alice Nguyen"))
                .andExpect(jsonPath("$.data.mssv").doesNotExist())
                .andExpect(jsonPath("$.data.batch").doesNotExist())
                .andExpect(jsonPath("$.data.academicYear").doesNotExist())
                .andExpect(jsonPath("$.data.facultyName").doesNotExist())
                .andExpect(jsonPath("$.data.trustLevel").value(1))
                .andReturn();

        JsonNode root = objectMapper.readTree(verifyResult.getResponse().getContentAsString());
        String jwt = root.path("data").path("token").asText();
        assertThat(jwt).isNotBlank();

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value("alice.student@example.invalid"))
                .andExpect(jsonPath("$.data.trustLevel").value(1));
    }

    @Test
    void disallowedDomainsAreBlocked() throws Exception {
        mvc.perform(post("/api/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"someone@gmail.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("DOMAIN_NOT_ALLOWED"));

        mvc.perform(post("/api/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"staff@hcmue.edu.vn\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FACULTY_EMAIL_NOT_ALLOWED"));
    }

    @Test
    void resendInvalidatesPriorOtp() throws Exception {
        String email = "resend@example.invalid";
        String firstOtp = sendOtpAndCaptureCode(email);
        String secondOtp = sendOtpAndCaptureCode(email);

        Integer invalidatedCount = jdbc.queryForObject(
                "SELECT count(*) FROM otps WHERE email = ? AND invalidated_at IS NOT NULL",
                Integer.class, email
        );
        assertThat(invalidatedCount).isEqualTo(1);

        if (!firstOtp.equals(secondOtp)) {
            mvc.perform(post("/api/auth/verify-otp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + firstOtp + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("OTP_MISMATCH"));
        }

        mvc.perform(post("/api/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + secondOtp + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void wrongAttemptsPersistAcrossBusinessExceptionsAndLockChallenge() throws Exception {
        String email = "attempts@example.invalid";
        String validOtp = sendOtpAndCaptureCode(email);
        String wrongOtp = validOtp.equals("000000") ? "111111" : "000000";

        mvc.perform(post("/api/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + wrongOtp + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("OTP_MISMATCH"));
        assertThat(jdbc.queryForObject("SELECT attempts FROM otps WHERE email = ?", Integer.class, email)).isEqualTo(1);

        mvc.perform(post("/api/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + wrongOtp + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("OTP_MISMATCH"));
        assertThat(jdbc.queryForObject("SELECT attempts FROM otps WHERE email = ?", Integer.class, email)).isEqualTo(2);

        mvc.perform(post("/api/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + wrongOtp + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MAX_ATTEMPTS_EXCEEDED"));
        assertThat(jdbc.queryForObject("SELECT attempts FROM otps WHERE email = ?", Integer.class, email)).isEqualTo(3);

        // Even the real OTP must now fail
        mvc.perform(post("/api/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + validOtp + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MAX_ATTEMPTS_EXCEEDED"));
    }

    @Test
    void expiredOtpIsRejectedByDatabaseClock() throws Exception {
        String email = "expired@example.invalid";
        String otp = sendOtpAndCaptureCode(email);

        jdbc.update("UPDATE otps SET expires_at = clock_timestamp() - interval '1 second' WHERE email = ?", email);

        mvc.perform(post("/api/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + otp + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("OTP_EXPIRED"));
    }

    @Test
    void concurrentVerifyAllowsAtMostOneConsumption() throws Exception {
        String email = "race@example.invalid";
        String otp = sendOtpAndCaptureCode(email);

        CyclicBarrier barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<Integer> attempt = () -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    otpService.verifyOtp(email, otp);
                    return 1;
                } catch (BusinessException ex) {
                    return 0;
                }
            };
            var first = executor.submit(attempt);
            var second = executor.submit(attempt);
            assertThat(first.get(15, TimeUnit.SECONDS) + second.get(15, TimeUnit.SECONDS)).isEqualTo(1);
        }

        Boolean verified = jdbc.queryForObject("SELECT verified FROM otps WHERE email = ?", Boolean.class, email);
        assertThat(verified).isTrue();
    }

    @Test
    void smtpFailureFailsClosedAndDiscardsChallenge() throws Exception {
        String email = "smtpfail@example.invalid";
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(SimpleMailMessage.class));

        mvc.perform(post("/api/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("MAIL_DELIVERY_FAILED"));

        Integer count = jdbc.queryForObject("SELECT count(*) FROM otps WHERE email = ?", Integer.class, email);
        assertThat(count).isZero();
    }

    @Test
    void hourlySendLimitBlocksSixthRequest() throws Exception {
        String email = "ratelimit@example.invalid";
        for (int i = 0; i < 5; i++) {
            sendOtpAndCaptureCode(email);
        }

        mvc.perform(post("/api/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));
    }
}
