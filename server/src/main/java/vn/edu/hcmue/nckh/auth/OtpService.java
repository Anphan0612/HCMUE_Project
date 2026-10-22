package vn.edu.hcmue.nckh.auth;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.auth.otp.OtpEntity;
import vn.edu.hcmue.nckh.auth.otp.OtpRepository;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.mail.MailService;
import vn.edu.hcmue.nckh.user.StudentEmailParser;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

@Service
public class OtpService {

    private final OtpRepository otpRepository;
    private final MailService mailService;
    private final StudentEmailParser emailParser;
    private final SecureRandom secureRandom = new SecureRandom();

    public OtpService(OtpRepository otpRepository, MailService mailService, StudentEmailParser emailParser) {
        this.otpRepository = otpRepository;
        this.mailService = mailService;
        this.emailParser = emailParser;
    }

    private String hashOtp(String otp) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] encodedHash = digest.digest(otp.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(encodedHash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 algorithm not available", e);
        }
    }

    @Transactional
    public void generateAndSendOtp(String rawEmail) {
        // 1. Kiểm tra định dạng email và domain sinh viên trường
        StudentEmailParser.ParsedStudentInfo studentInfo = emailParser.parse(rawEmail);
        String email = studentInfo.rawEmail().toLowerCase().trim();

        // 2. Kiểm tra giới hạn số lần gửi trong 1 giờ (Tối đa 5 lần)
        Instant oneHourAgo = Instant.now().minus(1, ChronoUnit.HOURS);
        List<OtpEntity> recentOtps = otpRepository.findAllByEmailAndCreatedAtAfter(email, oneHourAgo);
        if (recentOtps.size() >= 5) {
            throw new BusinessException("Bạn đã yêu cầu gửi mã quá 5 lần trong 1 giờ qua. Vui lòng thử lại sau.", 
                    HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT_EXCEEDED");
        }

        // 3. Sinh mã ngẫu nhiên 6 chữ số
        int code = 100000 + secureRandom.nextInt(900000);
        String otpCode = String.valueOf(code);
        String otpHash = hashOtp(otpCode);

        // 4. Lưu vào database với thời hạn 5 phút
        Instant expiresAt = Instant.now().plus(5, ChronoUnit.MINUTES);
        OtpEntity entity = new OtpEntity(email, otpHash, expiresAt);
        otpRepository.save(entity);

        // 5. Gửi email qua MailService
        mailService.sendOtpMail(email, otpCode);
    }

    @Transactional
    public boolean verifyOtp(String rawEmail, String otpCode) {
        if (otpCode == null || otpCode.trim().length() != 6) {
            throw new BusinessException("Mã OTP phải gồm đúng 6 chữ số", HttpStatus.BAD_REQUEST, "INVALID_OTP_FORMAT");
        }

        String email = rawEmail.toLowerCase().trim();
        Optional<OtpEntity> opt = otpRepository.findTopByEmailAndVerifiedFalseOrderByCreatedAtDesc(email);

        if (opt.isEmpty()) {
            throw new BusinessException("Không tìm thấy mã OTP nào đang chờ xác thực cho email này. Vui lòng bấm gửi mã mới.", 
                    HttpStatus.NOT_FOUND, "OTP_NOT_FOUND");
        }

        OtpEntity entity = opt.get();

        // Kiểm tra hết hạn
        if (Instant.now().isAfter(entity.getExpiresAt())) {
            throw new BusinessException("Mã OTP đã hết hạn (quá 5 phút). Vui lòng yêu cầu mã mới.", 
                    HttpStatus.BAD_REQUEST, "OTP_EXPIRED");
        }

        // Kiểm tra số lần thử tối đa
        if (entity.getAttempts() >= entity.getMaxAttempts()) {
            throw new BusinessException("Bạn đã nhập sai quá số lần cho phép (3 lần). Mã này đã bị vô hiệu hóa.", 
                    HttpStatus.BAD_REQUEST, "MAX_ATTEMPTS_EXCEEDED");
        }

        // Tăng số lần thử
        entity.setAttempts(entity.getAttempts() + 1);

        // So khớp hash
        String inputHash = hashOtp(otpCode.trim());
        if (!inputHash.equals(entity.getOtpHash())) {
            otpRepository.save(entity);
            int remaining = entity.getMaxAttempts() - entity.getAttempts();
            throw new BusinessException("Mã OTP không chính xác. Bạn còn " + remaining + " lần thử.", 
                    HttpStatus.BAD_REQUEST, "OTP_MISMATCH");
        }

        // Xác thực thành công
        entity.setVerified(true);
        otpRepository.save(entity);
        return true;
    }
}
