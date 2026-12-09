package vn.edu.hcmue.nckh.user;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Validates and normalizes student email addresses strictly by domain.
 * Per ADR-001 §3, OTP to @student.hcmue.edu.vn proves mailbox access only;
 * this validator never infers MSSV, faculty, batch, or official student status.
 */
@Component
public class StudentEmailValidator {

    private static final Pattern LOCAL_PART_PATTERN = Pattern.compile("^[a-z0-9._%+-]{1,64}$");
    private static final int MAX_EMAIL_LENGTH = 254;

    private final Set<String> allowedDomains;

    public StudentEmailValidator() {
        this("student.hcmue.edu.vn");
    }

    @Autowired
    public StudentEmailValidator(
            @Value("${app.auth.allowed-email-domains:student.hcmue.edu.vn}") String allowedDomainsConfig
    ) {
        Set<String> parsed = Arrays.stream(allowedDomainsConfig.split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isBlank())
                .collect(Collectors.toUnmodifiableSet());
        this.allowedDomains = parsed.isEmpty() ? Set.of("student.hcmue.edu.vn") : parsed;
    }

    public String normalizeAndValidate(String rawEmail) {
        if (rawEmail == null || rawEmail.isBlank()) {
            throw new BusinessException("Email không được để trống", HttpStatus.BAD_REQUEST, "INVALID_EMAIL");
        }

        // Reject control characters, non-ASCII Unicode (e.g. NBSP, zero-width, full-width @), and display-name wrappers
        for (int i = 0; i < rawEmail.length(); i++) {
            char c = rawEmail.charAt(i);
            if (c < 0x20 || c >= 0x7F || c == '<' || c == '>') {
                throw new BusinessException("Định dạng email không hợp lệ", HttpStatus.BAD_REQUEST, "INVALID_EMAIL");
            }
        }

        String normalized = rawEmail.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() > MAX_EMAIL_LENGTH || normalized.chars().anyMatch(Character::isWhitespace)) {
            throw new BusinessException("Định dạng email không hợp lệ", HttpStatus.BAD_REQUEST, "INVALID_EMAIL");
        }

        int atIndex = normalized.indexOf('@');
        if (atIndex <= 0 || atIndex != normalized.lastIndexOf('@') || atIndex == normalized.length() - 1) {
            throw new BusinessException("Định dạng email không hợp lệ", HttpStatus.BAD_REQUEST, "INVALID_EMAIL");
        }

        String localPart = normalized.substring(0, atIndex);
        String domain = normalized.substring(atIndex + 1);

        if (!LOCAL_PART_PATTERN.matcher(localPart).matches()
                || localPart.startsWith(".")
                || localPart.endsWith(".")
                || localPart.contains("..")) {
            throw new BusinessException("Định dạng email không hợp lệ", HttpStatus.BAD_REQUEST, "INVALID_EMAIL");
        }

        if ("hcmue.edu.vn".equals(domain) && !allowedDomains.contains(domain)) {
            throw new BusinessException(
                    "Tài khoản cán bộ/giảng viên (@hcmue.edu.vn) không thuộc phạm vi đăng nhập sinh viên",
                    HttpStatus.FORBIDDEN,
                    "FACULTY_EMAIL_NOT_ALLOWED"
            );
        }

        if (!allowedDomains.contains(domain)) {
            throw new BusinessException(
                    "Chỉ chấp nhận email sinh viên thuộc miền @student.hcmue.edu.vn",
                    HttpStatus.BAD_REQUEST,
                    "DOMAIN_NOT_ALLOWED"
            );
        }

        return normalized;
    }
}
