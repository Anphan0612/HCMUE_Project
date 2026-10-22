package vn.edu.hcmue.nckh.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    @Autowired(required = false)
    private JavaMailSender mailSender;

    public void sendOtpMail(String toEmail, String otpCode) {
        String subject = "[HCMUE NCKH] Mã xác thực đăng nhập: " + otpCode;
        String content = String.format("""
                Chào bạn,
                
                Mã xác thực (OTP) để đăng nhập vào Cổng thông tin NCKH Khoa Khoa học Giáo dục (HCMUE) của bạn là:
                
                =========================
                     MÃ OTP: %s
                =========================
                
                Mã này có hiệu lực trong vòng 5 phút. Vui lòng không chia sẻ mã này cho bất kỳ ai.
                
                Trân trọng,
                Khoa Khoa học Giáo dục - Trường ĐH Sư phạm TP.HCM
                """, otpCode);

        // Always print to console in dev mode
        log.info("\n======================================================\n[OUTLOOK OTP SENDER] Gửi đến: {}\nMÃ OTP: {}\n======================================================", toEmail, otpCode);

        if (mailSender != null) {
            try {
                SimpleMailMessage message = new SimpleMailMessage();
                message.setTo(toEmail);
                message.setSubject(subject);
                message.setText(content);
                mailSender.send(message);
                log.info("Đã gửi email OTP qua SMTP đến: {}", toEmail);
            } catch (Exception ex) {
                log.warn("Không thể gửi email qua SMTP server (có thể do chưa cấu hình mật khẩu ứng dụng Outlook). Mã OTP đã hiển thị ở console: {}", ex.getMessage());
            }
        }
    }
}
