package vn.edu.hcmue.nckh.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Fail-closed OTP mail adapter.
 * Never logs plaintext OTP codes and never swallows SMTP delivery errors.
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    private final JavaMailSender mailSender;
    private final String mailHost;
    private final String mailFrom;
    private final boolean allowlistEnabled;
    private final Set<String> recipientAllowlist;

    public MailService(
            @Autowired(required = false) JavaMailSender mailSender,
            @Value("${spring.mail.host:}") String mailHost,
            @Value("${app.mail.from:no-reply@hcmue-nckh.invalid}") String mailFrom,
            @Value("${app.mail.allowlist-enabled:false}") boolean allowlistEnabled,
            @Value("${app.mail.recipient-allowlist:}") String recipientAllowlistConfig
    ) {
        this.mailSender = mailSender;
        this.mailHost = mailHost == null ? "" : mailHost.trim();
        this.mailFrom = mailFrom == null ? "" : mailFrom.trim();
        this.allowlistEnabled = allowlistEnabled;
        this.recipientAllowlist = Arrays.stream((recipientAllowlistConfig == null ? "" : recipientAllowlistConfig).split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }

    public void assertDeliveryAllowed(String normalizedEmail) {
        if (allowlistEnabled && !recipientAllowlist.contains(normalizedEmail)) {
            log.warn("Blocked OTP mail to non-allowlisted recipient: {}", maskEmail(normalizedEmail));
            throw new BusinessException(
                    "Địa chỉ email chưa nằm trong danh sách cho phép thử nghiệm trên môi trường này.",
                    HttpStatus.FORBIDDEN,
                    "RECIPIENT_NOT_ALLOWLISTED"
            );
        }

        if (mailSender == null || mailHost.isBlank()) {
            log.error("SMTP mail sender is not configured; failing closed for recipient {}", maskEmail(normalizedEmail));
            throw new BusinessException(
                    "Dịch vụ gửi email OTP chưa được cấu hình. Không thể gửi mã xác thực.",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MAIL_DELIVERY_FAILED"
            );
        }
    }

    public void sendOtpMail(String normalizedEmail, String otpCode, int expirationMinutes) {
        assertDeliveryAllowed(normalizedEmail);

        String subject = "[Khảo sát NCKH SV] Mã xác thực đăng nhập";
        String content = String.format("""
                Xin chào,

                Mã xác thực (OTP) để đăng nhập vào nền tảng khảo sát NCKH sinh viên (dự án cá nhân, không phải hệ thống chính thức của Trường/Khoa) là:

                %s

                Mã có hiệu lực trong %d phút và chỉ sử dụng một lần. Không chia sẻ mã này cho bất kỳ ai.
                Nếu bạn không thực hiện yêu cầu này, vui lòng bỏ qua email.
                """, otpCode, expirationMinutes);

        try {
            SimpleMailMessage message = new SimpleMailMessage();
            if (!mailFrom.isBlank()) {
                message.setFrom(mailFrom);
            }
            message.setTo(normalizedEmail);
            message.setSubject(subject);
            message.setText(content);
            mailSender.send(message);
            log.info("Dispatched OTP email via SMTP to {}", maskEmail(normalizedEmail));
        } catch (RuntimeException ex) {
            log.error("Failed to dispatch OTP email via SMTP to {} ({})",
                    maskEmail(normalizedEmail), ex.getClass().getSimpleName());
            throw new BusinessException(
                    "Không thể gửi email OTP qua máy chủ SMTP. Vui lòng thử lại sau.",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MAIL_DELIVERY_FAILED"
            );
        }
    }

    static String maskEmail(String email) {
        if (email == null) {
            return "***";
        }
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***" + (at >= 0 ? email.substring(at) : "");
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
