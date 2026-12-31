package vn.edu.hcmue.nckh.infrastructure;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserService;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S2-02 PostgreSQL 16 integration tests covering:
 * - Unauthenticated rejection (401) on /api/surveys/** and /api/wallet/**
 * - Real SPA CSRF cookie + X-XSRF-TOKEN header enforcement (403 CSRF_TOKEN_INVALID)
 * - HttpOnly/SameSite/Path cookie issuance & HMAC-only persistence in auth_sessions
 * - Session fixation rotation on re-login
 * - Immediate API revocation on POST /api/auth/logout and UserService.lockAccount(...)
 * - Blocked OTP re-login for LOCKED accounts (403 ACCOUNT_LOCKED)
 * - DB clock_timestamp() idle/max expiration
 * - Principal-first Zero-IDOR ownership checks (403 ACCESS_DENIED)
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.auth.allowed-email-domains=example.invalid",
        "spring.mail.host=mailpit.invalid",
        "app.mail.allowlist-enabled=false",
        "app.otp.resend-cooldown-seconds=0"
})
class SessionLifecyclePostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserService userService;

    @MockitoBean
    private JavaMailSender mailSender;

    @BeforeEach
    void cleanTables() {
        reset(mailSender);
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("DELETE FROM otp_rate_limit_events");
        jdbc.update("DELETE FROM otps");
        jdbc.execute("TRUNCATE TABLE ledger_entries, ledger_journals, wallet_holds, transactions, submissions, surveys, wallets RESTART IDENTITY CASCADE");
        jdbc.update("DELETE FROM users WHERE email LIKE '%@example.invalid'");
    }

    private Cookie fetchCsrfCookie() throws Exception {
        MvcResult res = mvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.headerName").value("X-XSRF-TOKEN"))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andReturn();
        Cookie xsrf = res.getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrf).isNotNull();
        return xsrf;
    }

    private Cookie loginWithRealSpaCsrf(String email, String fullName) throws Exception {
        Cookie xsrf = fetchCsrfCookie();

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        mvc.perform(post("/api/auth/send-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isOk());

        verify(mailSender, atLeastOnce()).send(captor.capture());
        Matcher matcher = OTP_REGEX.matcher(captor.getValue().getText());
        assertThat(matcher.find()).isTrue();
        String otp = matcher.group(1);

        MvcResult verifyRes = mvc.perform(post("/api/auth/verify-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + otp + "\",\"fullName\":\"" + fullName + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").doesNotExist())
                .andReturn();

        Cookie sessionCookie = verifyRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(sessionCookie).isNotNull();
        assertThat(sessionCookie.isHttpOnly()).isTrue();
        assertThat(sessionCookie.getPath()).isEqualTo(AuthCookieHelper.SESSION_COOKIE_PATH);

        List<String> setCookieHeaders = verifyRes.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(setCookieHeaders)
                .anySatisfy(h -> assertThat(h)
                        .contains("HCMUE_SESSION=")
                        .contains("HttpOnly")
                        .contains("SameSite=Lax")
                        .contains("Path=/api"));

        return sessionCookie;
    }

    @Test
    void unauthenticatedRequestsToSurveysAndWalletAreRejectedWith401() throws Exception {
        mvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mvc.perform(get("/api/surveys"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mvc.perform(get("/api/surveys/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        Cookie xsrf = fetchCsrfCookie();

        mvc.perform(post("/api/surveys?creatorId=1")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mvc.perform(get("/api/wallet/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mvc.perform(post("/api/wallet/1/topup?amount=50000")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void mutatingEndpointsRequireValidCsrfTokenMatchingXsrfCookie() throws Exception {
        // 1. Missing XSRF cookie & header -> 403 CSRF_TOKEN_INVALID
        mvc.perform(post("/api/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"csrf@example.invalid\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // 2. Mismatched header -> 403 CSRF_TOKEN_INVALID
        Cookie xsrf = fetchCsrfCookie();
        mvc.perform(post("/api/auth/send-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", "wrong-csrf-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"csrf@example.invalid\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // 3. Matching cookie + header -> 200 OK
        mvc.perform(post("/api/auth/send-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"csrf@example.invalid\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void logoutImmediatelyRevokesSessionAndRotatesPreviousSessionOnReLogin() throws Exception {
        String email = "logout-flow@example.invalid";
        Cookie firstSession = loginWithRealSpaCsrf(email, "Session Student");

        // DB stores 64-hex HMAC hash, never the raw cookie value
        String storedTokenHash = jdbc.queryForObject(
                "SELECT token_hash FROM auth_sessions WHERE revoked_at IS NULL",
                String.class
        );
        assertThat(storedTokenHash).hasSize(64).isNotEqualTo(firstSession.getValue());

        // Authenticated endpoints succeed with valid cookie
        mvc.perform(get("/api/auth/me").cookie(firstSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(email));
        mvc.perform(get("/api/surveys").cookie(firstSession))
                .andExpect(status().isOk());

        // Logout with real CSRF cookie + header
        Cookie xsrf = fetchCsrfCookie();
        MvcResult logoutRes = mvc.perform(post("/api/auth/logout")
                        .cookie(firstSession, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.loggedOut").value(true))
                .andReturn();

        Cookie cleared = logoutRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isZero();

        // Replaying the revoked session cookie immediately fails with 401
        mvc.perform(get("/api/auth/me").cookie(firstSession))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        mvc.perform(get("/api/surveys").cookie(firstSession))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // Session fixation check: logging in while sending an existing session revokes the prior session
        Cookie secondSession = loginWithRealSpaCsrf(email, "Session Student");
        Cookie xsrf2 = fetchCsrfCookie();
        mvc.perform(post("/api/auth/send-otp")
                        .cookie(xsrf2)
                        .header("X-XSRF-TOKEN", xsrf2.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, atLeastOnce()).send(captor.capture());
        Matcher matcher = OTP_REGEX.matcher(captor.getValue().getText());
        assertThat(matcher.find()).isTrue();

        MvcResult rotatedLogin = mvc.perform(post("/api/auth/verify-otp")
                        .cookie(secondSession, xsrf2)
                        .header("X-XSRF-TOKEN", xsrf2.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + matcher.group(1) + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie thirdSession = rotatedLogin.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(thirdSession).isNotNull();
        assertThat(thirdSession.getValue()).isNotEqualTo(secondSession.getValue());

        mvc.perform(get("/api/auth/me").cookie(secondSession))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(thirdSession))
                .andExpect(status().isOk());
    }

    @Test
    void lockingAccountImmediatelyRevokesAllSessionsAndBlocksOtpReLogin() throws Exception {
        String email = "locked-user@example.invalid";
        Cookie sessionCookie = loginWithRealSpaCsrf(email, "Locked Student");
        User user = userService.findByEmail(email).orElseThrow();

        // Lock account: all active sessions must immediately lose API access
        userService.lockAccount(user.getId(), "Vi phạm quy chế thử nghiệm");

        mvc.perform(get("/api/auth/me").cookie(sessionCookie))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_LOCKED"));

        mvc.perform(get("/api/wallet/" + user.getId()).cookie(sessionCookie))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_LOCKED"));

        // Re-login via OTP must not leak lock status at send-otp, but must refuse session issuance at verify-otp
        Cookie xsrf = fetchCsrfCookie();
        mvc.perform(post("/api/auth/send-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, atLeastOnce()).send(captor.capture());
        Matcher matcher = OTP_REGEX.matcher(captor.getValue().getText());
        assertThat(matcher.find()).isTrue();

        MvcResult blockedVerify = mvc.perform(post("/api/auth/verify-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + matcher.group(1) + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_LOCKED"))
                .andReturn();

        Cookie newCookie = blockedVerify.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(newCookie == null || newCookie.getMaxAge() == 0).isTrue();
    }

    @Test
    void expiredSessionByDbClockIsRejectedImmediately() throws Exception {
        String email = "expired-session@example.invalid";
        Cookie sessionCookie = loginWithRealSpaCsrf(email, "Expired Student");

        jdbc.update("UPDATE auth_sessions SET expires_at = clock_timestamp() - interval '1 second'");

        mvc.perform(get("/api/auth/me").cookie(sessionCookie))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void authenticatedUserCannotAccessOrMutateAnotherUsersWalletOrCreatorId() throws Exception {
        Cookie cookieA = loginWithRealSpaCsrf("student-a@example.invalid", "Student A");
        Cookie cookieB = loginWithRealSpaCsrf("student-b@example.invalid", "Student B");

        User userA = userService.findByEmail("student-a@example.invalid").orElseThrow();
        User userB = userService.findByEmail("student-b@example.invalid").orElseThrow();

        // User A can access own wallet
        mvc.perform(get("/api/wallet/" + userA.getId()).cookie(cookieA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(userA.getId()));

        // User A accessing User B's wallet -> 403 ACCESS_DENIED (Zero IDOR)
        mvc.perform(get("/api/wallet/" + userB.getId()).cookie(cookieA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        Cookie xsrf = fetchCsrfCookie();
        mvc.perform(post("/api/wallet/" + userB.getId() + "/topup?amount=100000")
                        .cookie(cookieA, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // User B creating survey claiming creatorId = userA -> 403 ACCESS_DENIED
        mvc.perform(post("/api/surveys?creatorId=" + userA.getId())
                        .cookie(cookieB, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Cross-user spoof test",
                                  "description": "Should fail ownership check",
                                  "externalFormUrl": "https://forms.example.invalid/1",
                                  "durationMinutes": 5,
                                  "targetResponses": 10
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
    }
}
