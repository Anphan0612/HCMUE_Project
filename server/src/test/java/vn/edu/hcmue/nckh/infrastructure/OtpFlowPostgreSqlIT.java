package vn.edu.hcmue.nckh.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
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
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.auth.OtpAttemptService;
import vn.edu.hcmue.nckh.auth.OtpService;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S1-05, S2-01 & S2-02 PostgreSQL integration tests using @example.invalid with mocked JavaMailSender.
 * Never sends real emails or uses @student.hcmue.edu.vn addresses.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.auth.allowed-email-domains=example.invalid",
        "spring.mail.host=mailpit.invalid",
        "app.mail.allowlist-enabled=false",
        "app.otp.resend-cooldown-seconds=60",
        "app.otp.hourly-send-limit=5",
        "app.otp.ip-hourly-send-limit=15",
        "app.otp.ip-verify-limit-15m=20",
        "app.otp.global-hourly-send-limit=200"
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
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("DELETE FROM otp_rate_limit_events");
        jdbc.update("DELETE FROM otps");
        jdbc.update("DELETE FROM users WHERE email LIKE '%@example.invalid'");
    }

    private String sendOtpAndCaptureCode(String rawEmail) throws Exception {
        return sendOtpAndCaptureCode(rawEmail, "203.0.113.10");
    }

    private String sendOtpAndCaptureCode(String rawEmail, String remoteAddr) throws Exception {
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        mvc.perform(post("/api/auth/send-otp")
                        .with(csrf())
                        .with(req -> {
                            req.setRemoteAddr(remoteAddr);
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + rawEmail + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.expiresInSeconds").value(300))
                .andExpect(jsonPath("$.data.resendCooldownSeconds").value(60));

        verify(mailSender, atLeastOnce()).send(captor.capture());
        SimpleMailMessage lastMessage = captor.getValue();
        Matcher matcher = OTP_REGEX.matcher(lastMessage.getText());
        assertThat(matcher.find()).as("Captured 6-digit OTP from dispatched email").isTrue();
        return matcher.group(1);
    }

    /**
     * Simulates 61 seconds passing on the PostgreSQL clock for the email cooldown bucket
     * while keeping the events inside the 1-hour sliding window.
     */
    private void ageEmailSendBeyondCooldown(String normalizedEmail) {
        String bucketKey = OtpService.PURPOSE_LOGIN + ":" + normalizedEmail;
        jdbc.update(
                """
                UPDATE otp_rate_limit_events
                SET created_at = clock_timestamp() - interval '61 seconds'
                WHERE bucket_type = ? AND bucket_key = ?
                """,
                OtpAttemptService.BUCKET_EMAIL_SEND,
                bucketKey
        );
    }

    @Test
    void fullOtpFlowIssuesHttpOnlySessionCookieVerifiesMeAndDoesNotInferProfileFields() throws Exception {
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
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ALICE.STUDENT@example.invalid\",\"otpCode\":\"" + otp + "\",\"fullName\":\"Alice Nguyen\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.email").value("alice.student@example.invalid"))
                .andExpect(jsonPath("$.data.fullName").value("Alice Nguyen"))
                .andExpect(jsonPath("$.data.token").doesNotExist())
                .andExpect(jsonPath("$.data.mssv").doesNotExist())
                .andExpect(jsonPath("$.data.batch").doesNotExist())
                .andExpect(jsonPath("$.data.academicYear").doesNotExist())
                .andExpect(jsonPath("$.data.facultyName").doesNotExist())
                .andExpect(jsonPath("$.data.trustLevel").value(1))
                .andReturn();

        JsonNode root = objectMapper.readTree(verifyResult.getResponse().getContentAsString());
        assertThat(root.path("data").path("token").isNull() || root.path("data").path("token").isMissingNode()).isTrue();

        Cookie sessionCookie = verifyResult.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(sessionCookie).isNotNull();
        assertThat(sessionCookie.isHttpOnly()).isTrue();
        assertThat(sessionCookie.getValue()).isNotBlank();

        mvc.perform(get("/api/auth/me").cookie(sessionCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value("alice.student@example.invalid"))
                .andExpect(jsonPath("$.data.trustLevel").value(1));
    }

    @Test
    void disallowedDomainsAreBlocked() throws Exception {
        mvc.perform(post("/api/auth/send-otp")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"someone@gmail.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("DOMAIN_NOT_ALLOWED"));

        mvc.perform(post("/api/auth/send-otp")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"staff@hcmue.edu.vn\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FACULTY_EMAIL_NOT_ALLOWED"));
    }

    @Test
    void resendCooldownBlocksImmediateSecondRequestWithin60Seconds() throws Exception {
        String email = "cooldown@example.invalid";
        sendOtpAndCaptureCode(email);

        mvc.perform(post("/api/auth/send-otp")
                        .with(csrf())
                        .with(req -> {
                            req.setRemoteAddr("203.0.113.10");
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));
    }

    @Test
    void resendInvalidatesPriorOtpAfterCooldown() throws Exception {
        String email = "resend@example.invalid";
        String firstOtp = sendOtpAndCaptureCode(email);
        ageEmailSendBeyondCooldown(email);
        String secondOtp = sendOtpAndCaptureCode(email);

        Integer invalidatedCount = jdbc.queryForObject(
                "SELECT count(*) FROM otps WHERE email = ? AND invalidated_at IS NOT NULL",
                Integer.class, email
        );
        Integer activeCount = jdbc.queryForObject(
                "SELECT count(*) FROM otps WHERE email = ? AND verified = false AND invalidated_at IS NULL",
                Integer.class, email
        );
        assertThat(invalidatedCount).isEqualTo(1);
        assertThat(activeCount).isEqualTo(1);

        if (!firstOtp.equals(secondOtp)) {
            mvc.perform(post("/api/auth/verify-otp")
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + firstOtp + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value(OtpService.VERIFICATION_FAILED_CODE));
        }

        mvc.perform(post("/api/auth/verify-otp")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + secondOtp + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void wrongAttemptsPersistAcrossBusinessExceptionsAndReturnUniformError() throws Exception {
        String email = "attempts@example.invalid";
        String validOtp = sendOtpAndCaptureCode(email);
        String wrongOtp = validOtp.equals("000000") ? "111111" : "000000";

        for (int expectedAttempt = 1; expectedAttempt <= 3; expectedAttempt++) {
            mvc.perform(post("/api/auth/verify-otp")
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + wrongOtp + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value(OtpService.VERIFICATION_FAILED_CODE))
                    .andExpect(jsonPath("$.message").value(OtpService.VERIFICATION_FAILED_MESSAGE));

            assertThat(jdbc.queryForObject("SELECT attempts FROM otps WHERE email = ?", Integer.class, email))
                    .isEqualTo(expectedAttempt);
        }

        // Even the real OTP must now fail with the exact same uniform error
        mvc.perform(post("/api/auth/verify-otp")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + validOtp + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(OtpService.VERIFICATION_FAILED_CODE))
                .andExpect(jsonPath("$.message").value(OtpService.VERIFICATION_FAILED_MESSAGE));
    }

    @Test
    void verifyErrorsAreUniformAndDoNotLeakChallengeOrAccountExistence() throws Exception {
        // 1. Unknown email with no OTP challenge
        MvcResult unknownEmailRes = mvc.perform(post("/api/auth/verify-otp")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"never-registered@example.invalid\",\"otpCode\":\"123456\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(OtpService.VERIFICATION_FAILED_CODE))
                .andReturn();

        // 2. Existing user whose OTP was already consumed (no active challenge)
        String existingEmail = "existing@example.invalid";
        String otp = sendOtpAndCaptureCode(existingEmail);
        mvc.perform(post("/api/auth/verify-otp")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + existingEmail + "\",\"otpCode\":\"" + otp + "\"}"))
                .andExpect(status().isOk());

        MvcResult consumedRes = mvc.perform(post("/api/auth/verify-otp")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + existingEmail + "\",\"otpCode\":\"" + otp + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(OtpService.VERIFICATION_FAILED_CODE))
                .andReturn();

        // 3. Expired OTP
        String expiredEmail = "expired-uniform@example.invalid";
        String expiredOtp = sendOtpAndCaptureCode(expiredEmail);
        jdbc.update("UPDATE otps SET expires_at = clock_timestamp() - interval '1 second' WHERE email = ?", expiredEmail);

        MvcResult expiredRes = mvc.perform(post("/api/auth/verify-otp")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + expiredEmail + "\",\"otpCode\":\"" + expiredOtp + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(OtpService.VERIFICATION_FAILED_CODE))
                .andReturn();

        // 4. Wrong OTP on active challenge
        String wrongEmail = "wrong-uniform@example.invalid";
        String realOtp = sendOtpAndCaptureCode(wrongEmail);
        String wrongOtp = realOtp.equals("000000") ? "111111" : "000000";

        MvcResult wrongRes = mvc.perform(post("/api/auth/verify-otp")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + wrongEmail + "\",\"otpCode\":\"" + wrongOtp + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(OtpService.VERIFICATION_FAILED_CODE))
                .andReturn();

        String expectedMessage = objectMapper.readTree(unknownEmailRes.getResponse().getContentAsString())
                .path("message").asText();
        assertThat(expectedMessage).isEqualTo(OtpService.VERIFICATION_FAILED_MESSAGE);
        assertThat(objectMapper.readTree(consumedRes.getResponse().getContentAsString()).path("message").asText())
                .isEqualTo(expectedMessage);
        assertThat(objectMapper.readTree(expiredRes.getResponse().getContentAsString()).path("message").asText())
                .isEqualTo(expectedMessage);
        assertThat(objectMapper.readTree(wrongRes.getResponse().getContentAsString()).path("message").asText())
                .isEqualTo(expectedMessage);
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
                    otpService.verifyOtp(email, otp, "203.0.113.20");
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
    void concurrentSendOtpSerializesAndLeavesAtMostOneActiveChallenge() throws Exception {
        String email = "concurrent-send@example.invalid";
        int threads = 6;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<String>> futures = new ArrayList<>();

        try (var executor = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                final String ip = "203.0.113." + (30 + i);
                futures.add(executor.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    try {
                        otpService.generateAndSendOtp(email, ip);
                        return "OK";
                    } catch (BusinessException ex) {
                        return ex.getErrorCode();
                    }
                }));
            }

            int okCount = 0;
            int rateLimitedCount = 0;
            for (Future<String> future : futures) {
                String outcome = future.get(15, TimeUnit.SECONDS);
                if ("OK".equals(outcome)) {
                    okCount++;
                } else if ("RATE_LIMIT_EXCEEDED".equals(outcome)) {
                    rateLimitedCount++;
                } else {
                    throw new AssertionError("Unexpected concurrent send outcome: " + outcome);
                }
            }
            // Advisory lock serializes concurrent sends: exactly 1 succeeds, 5 hit cooldown
            assertThat(okCount).isEqualTo(1);
            assertThat(rateLimitedCount).isEqualTo(threads - 1);
        }

        Integer activeCount = jdbc.queryForObject(
                "SELECT count(*) FROM otps WHERE email = ? AND verified = false AND invalidated_at IS NULL",
                Integer.class, email
        );
        assertThat(activeCount).isEqualTo(1);
    }

    @Test
    void concurrentSendsFromSameIpAcrossEmailsRespectIpCapWithoutDeadlock() throws Exception {
        String sharedIp = "203.0.113.77";
        // Seed 12 prior IP_SEND events so only 3 slots remain out of 15/hour
        for (int i = 0; i < 12; i++) {
            jdbc.update(
                    "INSERT INTO otp_rate_limit_events (bucket_type, bucket_key, created_at) VALUES (?, ?, clock_timestamp())",
                    OtpAttemptService.BUCKET_IP_SEND,
                    sharedIp
            );
        }

        int threads = 6;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<String>> futures = new ArrayList<>();
        try (var executor = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                final String email = "burst-" + i + "@example.invalid";
                futures.add(executor.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    try {
                        otpService.generateAndSendOtp(email, sharedIp);
                        return "OK";
                    } catch (BusinessException ex) {
                        return ex.getErrorCode();
                    }
                }));
            }

            int okCount = 0;
            int rateLimitedCount = 0;
            for (Future<String> future : futures) {
                String outcome = future.get(15, TimeUnit.SECONDS);
                if ("OK".equals(outcome)) {
                    okCount++;
                } else if ("RATE_LIMIT_EXCEEDED".equals(outcome)) {
                    rateLimitedCount++;
                } else {
                    throw new AssertionError("Unexpected IP burst outcome: " + outcome);
                }
            }
            assertThat(okCount).isEqualTo(3);
            assertThat(rateLimitedCount).isEqualTo(3);
        }
    }

    @Test
    void smtpFailureFailsClosedInvalidatesChallengeAndAllowsImmediateRetryOnRecovery() throws Exception {
        String email = "smtpfail@example.invalid";
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(SimpleMailMessage.class));

        mvc.perform(post("/api/auth/send-otp")
                        .with(csrf())
                        .with(req -> {
                            req.setRemoteAddr("203.0.113.40");
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("MAIL_DELIVERY_FAILED"));

        Integer activeCount = jdbc.queryForObject(
                "SELECT count(*) FROM otps WHERE email = ? AND verified = false AND invalidated_at IS NULL",
                Integer.class, email
        );
        Integer invalidatedCount = jdbc.queryForObject(
                "SELECT count(*) FROM otps WHERE email = ? AND invalidated_at IS NOT NULL",
                Integer.class, email
        );
        Integer ipEventCount = jdbc.queryForObject(
                "SELECT count(*) FROM otp_rate_limit_events WHERE bucket_type = ? AND bucket_key = ?",
                Integer.class, OtpAttemptService.BUCKET_IP_SEND, "203.0.113.40"
        );
        assertThat(activeCount).isZero();
        assertThat(invalidatedCount).isEqualTo(1);
        assertThat(ipEventCount).isEqualTo(1);

        // Once SMTP recovers, the legitimate student can retry immediately (EMAIL_SEND cooldown released)
        reset(mailSender);
        String recoveredOtp = sendOtpAndCaptureCode(email, "203.0.113.40");
        assertThat(recoveredOtp).matches("^\\d{6}$");
    }

    @Test
    void hourlySendLimitBlocksSixthRequest() throws Exception {
        String email = "ratelimit@example.invalid";
        for (int i = 0; i < 5; i++) {
            if (i > 0) {
                ageEmailSendBeyondCooldown(email);
            }
            sendOtpAndCaptureCode(email);
        }
        ageEmailSendBeyondCooldown(email);

        mvc.perform(post("/api/auth/send-otp")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));
    }

    @Test
    void ipRateLimitsBlockExcessiveSendAndVerifyAndIgnoreSpoofedXForwardedFor() throws Exception {
        // 1. Per-IP send limit (15/hour) cannot be bypassed by rotating X-Forwarded-For headers
        String sendIp = "203.0.113.50";
        for (int i = 0; i < 15; i++) {
            final int idx = i;
            mvc.perform(post("/api/auth/send-otp")
                            .with(csrf())
                            .with(req -> {
                                req.setRemoteAddr(sendIp);
                                return req;
                            })
                            .header("X-Forwarded-For", "198.51.100." + (idx + 1))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"ip-send-" + idx + "@example.invalid\"}"))
                    .andExpect(status().isOk());
        }

        mvc.perform(post("/api/auth/send-otp")
                        .with(csrf())
                        .with(req -> {
                            req.setRemoteAddr(sendIp);
                            return req;
                        })
                        .header("X-Forwarded-For", "198.51.100.250")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ip-send-16@example.invalid\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));

        // 2. Per-IP verify limit (20/15m) cannot be bypassed by rotating X-Forwarded-For headers
        String verifyIp = "203.0.113.60";
        for (int i = 0; i < 20; i++) {
            final int idx = i;
            mvc.perform(post("/api/auth/verify-otp")
                            .with(csrf())
                            .with(req -> {
                                req.setRemoteAddr(verifyIp);
                                return req;
                            })
                            .header("X-Forwarded-For", "192.0.2." + (idx + 1))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"probe-" + idx + "@example.invalid\",\"otpCode\":\"123456\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value(OtpService.VERIFICATION_FAILED_CODE));
        }

        mvc.perform(post("/api/auth/verify-otp")
                        .with(csrf())
                        .with(req -> {
                            req.setRemoteAddr(verifyIp);
                            return req;
                        })
                        .header("X-Forwarded-For", "192.0.2.250")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"probe-21@example.invalid\",\"otpCode\":\"123456\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));
    }

    @Test
    void globalSendLimitBlocksWhenSystemCapIsReached() throws Exception {
        for (int i = 0; i < 199; i++) {
            jdbc.update(
                    "INSERT INTO otp_rate_limit_events (bucket_type, bucket_key, created_at) VALUES (?, 'ALL', clock_timestamp())",
                    OtpAttemptService.BUCKET_GLOBAL_SEND
            );
        }

        // 200th global send succeeds
        sendOtpAndCaptureCode("global-200@example.invalid", "203.0.113.80");

        // 201st global send from a brand-new email & IP is blocked
        mvc.perform(post("/api/auth/send-otp")
                        .with(csrf())
                        .with(req -> {
                            req.setRemoteAddr("203.0.113.81");
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"global-201@example.invalid\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));
    }
}
