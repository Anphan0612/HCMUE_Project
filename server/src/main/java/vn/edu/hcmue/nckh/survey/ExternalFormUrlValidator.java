package vn.edu.hcmue.nckh.survey;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Validates external survey form URLs (Google Forms / Microsoft Forms / HTTPS hosts).
 * Enforces HTTPS-only, rejects credentials, non-default ports, whitespace/control chars,
 * localhost/private/internal names, and literal IP addresses to prevent phishing/SSRF risks.
 */
@Component
public class ExternalFormUrlValidator {

    public static final int MAX_URL_LENGTH = 1000;

    private static final Pattern IPV4_PATTERN = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern ALL_DIGITS_PATTERN = Pattern.compile("^\\d+$");
    private static final Pattern DNS_LABEL_PATTERN = Pattern.compile("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$");
    private static final Pattern ALPHA_TLD_PATTERN = Pattern.compile("^[a-z]{2,63}$");

    public String validateAndNormalize(String rawUrl) {
        if (rawUrl == null) {
            throw invalidUrl("Liên kết form khảo sát không được để trống.");
        }

        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) {
            throw invalidUrl("Liên kết form khảo sát không được để trống.");
        }
        if (trimmed.length() > MAX_URL_LENGTH) {
            throw invalidUrl("Liên kết form khảo sát không được vượt quá " + MAX_URL_LENGTH + " ký tự.");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch <= 0x1F || ch == 0x7F || Character.isWhitespace(ch)) {
                throw invalidUrl("Liên kết form khảo sát không được chứa khoảng trắng hoặc ký tự điều khiển.");
            }
        }

        final URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException ex) {
            throw invalidUrl("Liên kết form khảo sát không đúng định dạng URL hợp lệ.");
        }

        String scheme = uri.getScheme();
        if (scheme == null || !"https".equalsIgnoreCase(scheme)) {
            throw invalidUrl("Liên kết form khảo sát bắt buộc phải sử dụng giao thức HTTPS (https://).");
        }
        if (uri.getRawUserInfo() != null) {
            throw invalidUrl("Liên kết form khảo sát không được chứa thông tin đăng nhập (user:pass@).");
        }

        int port = uri.getPort();
        if (port != -1 && port != 443) {
            throw invalidUrl("Liên kết form khảo sát chỉ hỗ trợ cổng HTTPS mặc định (443).");
        }

        String rawHost = uri.getHost();
        if (rawHost == null || rawHost.isBlank()) {
            throw invalidUrl("Liên kết form khảo sát thiếu tên miền hợp lệ.");
        }

        String host = rawHost.toLowerCase(Locale.ROOT);
        validateHost(host);

        // Normalize only scheme & host casing while preserving original path/query encoding
        int schemeSepIdx = trimmed.indexOf("://");
        if (schemeSepIdx < 0) {
            throw invalidUrl("Liên kết form khảo sát phải bắt đầu bằng https://.");
        }
        int authorityStart = schemeSepIdx + 3;
        int authorityEnd = trimmed.length();
        for (int i = authorityStart; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch == '/' || ch == '?' || ch == '#') {
                authorityEnd = i;
                break;
            }
        }
        String normalizedAuthority = port == 443 ? host + ":443" : host;
        return "https://" + normalizedAuthority + trimmed.substring(authorityEnd);
    }

    private static void validateHost(String host) {
        if (host.startsWith("[") || host.endsWith("]") || host.contains(":")) {
            throw invalidUrl("Không chấp nhận địa chỉ IPv6 trực tiếp làm liên kết form khảo sát.");
        }
        if (host.endsWith(".")) {
            throw invalidUrl("Tên miền liên kết form khảo sát không hợp lệ.");
        }
        if (host.equals("localhost")
                || host.endsWith(".localhost")
                || host.endsWith(".local")
                || host.endsWith(".internal")
                || host.endsWith(".home.arpa")) {
            throw invalidUrl("Không chấp nhận tên miền nội bộ hoặc localhost cho form khảo sát.");
        }
        if (IPV4_PATTERN.matcher(host).matches() || ALL_DIGITS_PATTERN.matcher(host).matches()) {
            throw invalidUrl("Không chấp nhận địa chỉ IP trực tiếp làm liên kết form khảo sát.");
        }
        if (!host.contains(".") || host.length() > 253) {
            throw invalidUrl("Tên miền liên kết form khảo sát không hợp lệ.");
        }

        String[] labels = host.split("\\.", -1);
        for (String label : labels) {
            if (!DNS_LABEL_PATTERN.matcher(label).matches()) {
                throw invalidUrl("Tên miền liên kết form khảo sát chứa nhãn không hợp lệ.");
            }
        }
        String tld = labels[labels.length - 1];
        if (!ALPHA_TLD_PATTERN.matcher(tld).matches()) {
            throw invalidUrl("Tên miền liên kết form khảo sát phải có phần mở rộng (TLD) hợp lệ.");
        }
    }

    private static BusinessException invalidUrl(String message) {
        return new BusinessException(message, HttpStatus.BAD_REQUEST, "INVALID_EXTERNAL_FORM_URL");
    }
}
