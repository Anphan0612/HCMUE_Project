package vn.edu.hcmue.nckh.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Resolves and normalizes the client IP address from HttpServletRequest.getRemoteAddr().
 * Never reads raw X-Forwarded-For headers directly; reverse-proxy forwarding is handled
 * strictly by Tomcat's native RemoteIpValve (server.forward-headers-strategy=native),
 * which walks X-Forwarded-For right-to-left for trusted internal proxies only.
 */
@Component
public class ClientIpResolver {

    public static final String UNKNOWN_IP = "unknown";
    private static final int MAX_IP_LENGTH = 64;

    public String resolve(HttpServletRequest request) {
        if (request == null) {
            return UNKNOWN_IP;
        }
        return normalize(request.getRemoteAddr());
    }

    public String normalize(String rawIp) {
        if (rawIp == null) {
            return UNKNOWN_IP;
        }
        String trimmed = rawIp.trim();
        if (trimmed.isEmpty()) {
            return UNKNOWN_IP;
        }

        // Strip IPv6 zone identifier if present (e.g. fe80::1%eth0)
        int zoneIdx = trimmed.indexOf('%');
        if (zoneIdx >= 0) {
            trimmed = trimmed.substring(0, zoneIdx);
        }

        // Normalize IPv4-mapped IPv6 addresses (::ffff:127.0.0.1 -> 127.0.0.1)
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("::ffff:") && lower.indexOf('.') > 0) {
            lower = lower.substring(7);
        } else if ("0:0:0:0:0:0:0:1".equals(lower)) {
            lower = "::1";
        }

        if (lower.isEmpty()) {
            return UNKNOWN_IP;
        }
        return lower.length() > MAX_IP_LENGTH ? lower.substring(0, MAX_IP_LENGTH) : lower;
    }
}
