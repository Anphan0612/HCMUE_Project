package vn.edu.hcmue.nckh.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.util.StringUtils;
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.auth.SessionService;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final SessionService sessionService;
    private final AuthCookieHelper authCookieHelper;
    private final ObjectMapper objectMapper;
    private final boolean swaggerEnabled;

    public SecurityConfig(
            SessionService sessionService,
            AuthCookieHelper authCookieHelper,
            ObjectMapper objectMapper,
            @Value("${springdoc.api-docs.enabled:true}") boolean swaggerEnabled
    ) {
        this.sessionService = sessionService;
        this.authCookieHelper = authCookieHelper;
        this.objectMapper = objectMapper;
        this.swaggerEnabled = swaggerEnabled;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookiePath("/");
        csrfRepository.setCookieCustomizer(cookie -> cookie
                .sameSite("Lax")
                .secure(authCookieHelper.isCookieSecure())
        );

        SessionAuthFilter sessionAuthFilter = new SessionAuthFilter(sessionService, authCookieHelper);

        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfRepository)
                        .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                )
                .cors(cors -> {}) // Uses CorsFilter bean
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers.frameOptions(HeadersConfigurer.FrameOptionsConfig::deny))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            String code = (String) request.getAttribute(SessionAuthFilter.ATTR_AUTH_FAILURE_CODE);
                            String message = (String) request.getAttribute(SessionAuthFilter.ATTR_AUTH_FAILURE_MESSAGE);
                            if (code == null) {
                                code = "UNAUTHORIZED";
                                message = "Chưa đăng nhập hoặc phiên đăng nhập đã hết hạn.";
                            }
                            writeJsonError(response, HttpServletResponse.SC_UNAUTHORIZED, message, code);
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            if (accessDeniedException instanceof CsrfException) {
                                writeJsonError(
                                        response,
                                        HttpServletResponse.SC_FORBIDDEN,
                                        "Mã bảo vệ CSRF không hợp lệ hoặc đã hết hạn. Vui lòng tải lại trang và thử lại.",
                                        "CSRF_TOKEN_INVALID"
                                );
                                return;
                            }
                            if (Boolean.TRUE.equals(request.getAttribute(SessionAuthFilter.ATTR_ADMIN_MFA_PENDING))) {
                                writeJsonError(
                                        response,
                                        HttpServletResponse.SC_FORBIDDEN,
                                        "Vui lòng hoàn tất xác thực hai yếu tố (MFA/TOTP) để truy cập chức năng quản trị.",
                                        "MFA_REQUIRED"
                                );
                                return;
                            }
                            writeJsonError(
                                    response,
                                    HttpServletResponse.SC_FORBIDDEN,
                                    "Bạn không có quyền truy cập tài nguyên này.",
                                    "ACCESS_DENIED"
                            );
                        })
                )
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll();
                    auth.requestMatchers(
                            HttpMethod.POST,
                            "/api/auth/send-otp",
                            "/api/auth/verify-otp",
                            "/api/auth/logout",
                            "/api/admin/auth/login"
                    ).permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/api/auth/me")
                            .hasAnyRole("STUDENT", "LECTURER", "ADMIN", "ADMIN_MFA_PENDING");
                    auth.requestMatchers("/api/admin/mfa/recovery-codes/regenerate").hasRole("ADMIN");
                    auth.requestMatchers(
                            "/api/admin/mfa/setup",
                            "/api/admin/mfa/confirm",
                            "/api/admin/mfa/verify",
                            "/api/admin/mfa/recover"
                    ).hasAnyRole("ADMIN_MFA_PENDING", "ADMIN");
                    auth.requestMatchers("/api/admin/**").hasRole("ADMIN");
                    auth.requestMatchers("/actuator/health", "/actuator/health/**").permitAll();
                    if (swaggerEnabled) {
                        auth.requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll();
                    }
                    // All non-MFA authenticated business routes explicitly exclude ROLE_ADMIN_MFA_PENDING -> 403 MFA_REQUIRED
                    auth.anyRequest().hasAnyRole("STUDENT", "LECTURER", "ADMIN");
                })
                .addFilterBefore(sessionAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private void writeJsonError(
            HttpServletResponse response,
            int status,
            String message,
            String errorCode
    ) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ApiResponse.error(message, errorCode));
    }

    /**
     * Spring Security 6 SPA CSRF handler: resolves raw X-XSRF-TOKEN header values sent from
     * CookieCsrfTokenRepository via CsrfTokenRequestAttributeHandler while keeping XOR BREACH
     * protection for request-attribute / form parameter tokens.
     */
    static final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

        private final CsrfTokenRequestHandler plain = new CsrfTokenRequestAttributeHandler();
        private final CsrfTokenRequestHandler xor = new XorCsrfTokenRequestAttributeHandler();

        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> csrfToken) {
            this.xor.handle(request, response, csrfToken);
        }

        @Override
        public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
            if (StringUtils.hasText(request.getHeader(csrfToken.getHeaderName()))) {
                return this.plain.resolveCsrfTokenValue(request, csrfToken);
            }
            return this.xor.resolveCsrfTokenValue(request, csrfToken);
        }
    }
}
