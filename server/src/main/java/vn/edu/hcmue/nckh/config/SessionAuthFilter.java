package vn.edu.hcmue.nckh.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.auth.SessionService;
import vn.edu.hcmue.nckh.user.User;

import java.io.IOException;
import java.util.Collections;
import java.util.Locale;
import java.util.Optional;

/**
 * Authenticates incoming requests via the server-backed HttpOnly HCMUE_SESSION cookie.
 * Intentionally NOT annotated with @Component so Spring Boot does not auto-register it
 * outside SecurityFilterChain.
 */
public class SessionAuthFilter extends OncePerRequestFilter {

    public static final String ATTR_AUTH_FAILURE_CODE = "HCMUE_AUTH_FAILURE_CODE";
    public static final String ATTR_AUTH_FAILURE_MESSAGE = "HCMUE_AUTH_FAILURE_MESSAGE";
    public static final String ATTR_ADMIN_MFA_PENDING = "HCMUE_ADMIN_MFA_PENDING";
    public static final String ATTR_MFA_VERIFIED = "HCMUE_MFA_VERIFIED";

    private final SessionService sessionService;
    private final AuthCookieHelper authCookieHelper;

    public SessionAuthFilter(SessionService sessionService, AuthCookieHelper authCookieHelper) {
        this.sessionService = sessionService;
        this.authCookieHelper = authCookieHelper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            Optional<String> tokenOpt = authCookieHelper.extractSessionToken(request);
            if (tokenOpt.isPresent()) {
                String rawToken = tokenOpt.get();
                SessionService.SessionValidationResult validation = sessionService.authenticateAndTouch(rawToken);
                switch (validation.status()) {
                    case VALID -> {
                        User user = validation.user();
                        String normalizedRole = user.getRole() == null
                                ? "STUDENT"
                                : user.getRole().trim().toUpperCase(Locale.ROOT);
                        request.setAttribute(ATTR_MFA_VERIFIED, validation.mfaVerified());

                        String grantedRole;
                        if ("ADMIN".equals(normalizedRole)) {
                            if (validation.mfaVerified()) {
                                grantedRole = "ROLE_ADMIN";
                            } else {
                                grantedRole = "ROLE_ADMIN_MFA_PENDING";
                                request.setAttribute(ATTR_ADMIN_MFA_PENDING, Boolean.TRUE);
                            }
                        } else {
                            grantedRole = "ROLE_" + normalizedRole;
                        }

                        UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                                user,
                                null,
                                Collections.singletonList(new SimpleGrantedAuthority(grantedRole))
                        );
                        SecurityContextHolder.getContext().setAuthentication(authToken);
                        if (validation.cookieRefreshed()) {
                            authCookieHelper.addSessionCookie(response, rawToken);
                        }
                    }
                    case ACCOUNT_LOCKED -> {
                        authCookieHelper.clearSessionCookie(response);
                        request.setAttribute(ATTR_AUTH_FAILURE_CODE, "ACCOUNT_LOCKED");
                        request.setAttribute(
                                ATTR_AUTH_FAILURE_MESSAGE,
                                "Tài khoản hiện đang tạm khóa. Vui lòng liên hệ quản trị viên."
                        );
                    }
                    case INVALID -> authCookieHelper.clearSessionCookie(response);
                }
            }
        }

        filterChain.doFilter(request, response);
    }
}
