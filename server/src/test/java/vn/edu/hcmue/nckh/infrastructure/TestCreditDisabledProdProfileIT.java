package vn.edu.hcmue.nckh.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.hcmue.nckh.admin.TotpCryptoService;
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies fail-closed HTTP behavior when app.wallet.test-credit-enabled=false (application-prod.yml default).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.auth.allowed-email-domains=example.invalid",
        "spring.mail.host=mailpit.invalid",
        "app.mail.allowlist-enabled=false",
        "app.otp.resend-cooldown-seconds=0",
        "app.wallet.release-mode=SIMULATED",
        "app.wallet.test-credit-enabled=false"
})
class TestCreditDisabledProdProfileIT {

    private static final String ADMIN_EMAIL = "prod-guard-admin@example.invalid";
    private static final String ADMIN_PASSWORD = "ProdGuardPassword#2026!";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TotpCryptoService totpCryptoService;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private JavaMailSender mailSender;

    @BeforeEach
    @AfterEach
    void cleanTables() {
        jdbc.update("DELETE FROM audit_logs");
        jdbc.update("DELETE FROM admin_recovery_codes");
        jdbc.update("DELETE FROM admin_mfa_secrets");
        jdbc.update("DELETE FROM admin_credentials");
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("DELETE FROM otp_rate_limit_events");
        jdbc.update("DELETE FROM otps");
        jdbc.execute("TRUNCATE TABLE ledger_entries, ledger_journals, wallet_holds, transactions, submissions, surveys, wallets RESTART IDENTITY CASCADE");
        jdbc.update("DELETE FROM users WHERE email LIKE '%@example.invalid'");
    }

    @Test
    void testCreditEndpointFailsClosedWhenDisabled() throws Exception {
        User admin = new User();
        admin.setEmail(ADMIN_EMAIL);
        admin.setFullName("Prod Guard Admin");
        admin.setRole("ADMIN");
        admin.setTrustLevel(2);
        admin.setAccountStatus("ACTIVE");
        admin.setProfileSelfDeclared(false);
        User savedAdmin = userRepository.saveAndFlush(admin);

        jdbc.update(
                """
                INSERT INTO admin_credentials (user_id, password_hash, failed_login_attempts, updated_at)
                VALUES (?, ?, 0, clock_timestamp())
                """,
                savedAdmin.getId(),
                passwordEncoder.encode(ADMIN_PASSWORD)
        );

        Cookie xsrf = mvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrf).isNotNull();

        Cookie pending = mvc.perform(post("/api/admin/auth/login")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ADMIN_EMAIL + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(pending).isNotNull();

        MvcResult setupRes = mvc.perform(post("/api/admin/mfa/setup")
                        .cookie(xsrf, pending)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andReturn();
        String secret = objectMapper.readTree(setupRes.getResponse().getContentAsString())
                .at("/data/base32Secret").asText();
        long dbEpoch = jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM clock_timestamp())::bigint", Long.class);
        String totp = totpCryptoService.computeTotpCode(secret, Math.floorDiv(dbEpoch, 30L));

        Cookie verified = mvc.perform(post("/api/admin/mfa/confirm")
                        .cookie(xsrf, pending)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + totp + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(verified).isNotNull();

        mvc.perform(post("/api/admin/wallet/test-credit")
                        .cookie(xsrf, verified)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUserId\":" + savedAdmin.getId() + ",\"amountVnd\":50000,\"reason\":\"Should be blocked\",\"idempotencyKey\":\"disabled-1\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("TEST_CREDIT_DISABLED"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journals", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wallets", Integer.class)).isZero();
    }
}
