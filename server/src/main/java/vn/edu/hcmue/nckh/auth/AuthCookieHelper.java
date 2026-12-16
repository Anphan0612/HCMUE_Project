package vn.edu.hcmue.nckh.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * Manages the HttpOnly opaque session cookie (HCMUE_SESSION) per ADR-001 §5.
 */
@Component
public class AuthCookieHelper {

    public static final String SESSION_COOKIE_NAME = "HCMUE_SESSION";
    public static final String SESSION_COOKIE_PATH = "/api";

    private final boolean cookieSecure;
    private final long sessionIdleMinutes;

    public AuthCookieHelper(
            @Value("${app.auth.cookie-secure:false}") boolean cookieSecure,
            @Value("${app.auth.session-idle-minutes:480}") long sessionIdleMinutes
    ) {
        this.cookieSecure = cookieSecure;
        this.sessionIdleMinutes = sessionIdleMinutes;
    }

    public boolean isCookieSecure() {
        return cookieSecure;
    }

    public Optional<String> extractSessionToken(HttpServletRequest request) {
        if (request == null || request.getCookies() == null) {
            return Optional.empty();
        }
        for (Cookie cookie : request.getCookies()) {
            if (SESSION_COOKIE_NAME.equals(cookie.getName())) {
                String value = cookie.getValue();
                if (value != null && !value.isBlank()) {
                    return Optional.of(value.trim());
                }
            }
        }
        return Optional.empty();
    }

    public void addSessionCookie(HttpServletResponse response, String rawToken) {
        ResponseCookie cookie = ResponseCookie.from(SESSION_COOKIE_NAME, rawToken)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path(SESSION_COOKIE_PATH)
                .maxAge(Duration.ofMinutes(sessionIdleMinutes))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void clearSessionCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(SESSION_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path(SESSION_COOKIE_PATH)
                .maxAge(Duration.ZERO)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
