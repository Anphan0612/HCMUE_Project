package vn.edu.hcmue.nckh.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import vn.edu.hcmue.nckh.auth.otp.OtpEntity;
import vn.edu.hcmue.nckh.auth.otp.OtpRepository;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.mail.MailService;
import vn.edu.hcmue.nckh.user.StudentEmailValidator;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
public class OtpService {

    public static final String PURPOSE_LOGIN = "LOGIN";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final OtpRepository otpRepository;
    private final OtpAttemptService otpAttemptService;
    private final MailService mailService;
    private final StudentEmailValidator emailValidator;
    private final SecureRandom secureRandom = new SecureRandom();

    private final byte[] hmacKeyBytes;
    private final int expirationMinutes;
    private final int maxAttempts;
    private final int hourlySendLimit;

    public OtpService(
            OtpRepository otpRepository,
            OtpAttemptService otpAttemptService,
            MailService mailService,
            StudentEmailValidator emailValidator,
            @Value("${app.otp.hmac-secret:${app.jwt.secret}}") String hmacSecret,
            @Value("${app.otp.expiration-minutes:5}") int expirationMinutes,
            @Value("${app.otp.max-attempts:3}") int maxAttempts,
            @Value("${app.otp.hourly-send-limit:5}") int hourlySendLimit
    ) {
        if (hmacSecret == null || hmacSecret.isBlank()) {
            throw new IllegalStateException("OTP HMAC secret must be configured");
        }
        this.otpRepository = otpRepository;
        this.otpAttemptService = otpAttemptService;
        this.mailService = mailService;
        this.emailValidator = emailValidator;
        this.hmacKeyBytes = hmacSecret.getBytes(StandardCharsets.UTF_8);
        this.expirationMinutes = expirationMinutes;
        this.maxAttempts = maxAttempts;
        this.hourlySendLimit = hourlySendLimit;
    }

    public int getExpirationSeconds() {
        return expirationMinutes * 60;
    }

    String computeOtpHmac(String normalizedEmail, String purpose, String challengeNonce, String otpCode) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(hmacKeyBytes, HMAC_ALGORITHM));
            String payload = "HCMUE-OTP-V1|" + purpose + "|" + normalizedEmail + "|" + challengeNonce + "|" + otpCode;
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Unable to compute OTP HMAC", ex);
        }
    }

    /**
     * Generates a single-use CSPRNG OTP, invalidates prior active codes, and dispatches
     * email outside any open DB transaction. Fails closed if SMTP delivery fails.
     */
    public String generateAndSendOtp(String rawEmail) {
        String normalizedEmail = emailValidator.normalizeAndValidate(rawEmail);

        // Fail closed before mutating DB if recipient allowlist or SMTP config is invalid
        mailService.assertDeliveryAllowed(normalizedEmail);

        String otpCode = String.format("%06d", secureRandom.nextInt(1_000_000));
        String challengeNonce = UUID.randomUUID().toString();
        String otpHmac = computeOtpHmac(normalizedEmail, PURPOSE_LOGIN, challengeNonce, otpCode);

        OtpEntity challenge = otpAttemptService.createChallenge(
                normalizedEmail,
                PURPOSE_LOGIN,
                challengeNonce,
                otpHmac,
                expirationMinutes,
                maxAttempts,
                hourlySendLimit
        );

        if (challenge == null) {
            throw new BusinessException(
                    "Bạn đã yêu cầu gửi mã quá " + hourlySendLimit + " lần trong 1 giờ qua. Vui lòng thử lại sau.",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "RATE_LIMIT_EXCEEDED"
            );
        }

        try {
            mailService.sendOtpMail(normalizedEmail, otpCode, expirationMinutes);
            return normalizedEmail;
        } catch (RuntimeException ex) {
            // Fail closed: remove undelivered challenge so it can never be guessed or used
            otpAttemptService.discardUndeliveredChallenge(challenge.getId());
            throw ex;
        }
    }

    /**
     * Verifies and atomically consumes an OTP using DB server time (clock_timestamp()).
     * Failed attempts are committed in an independent transaction so exceptions never roll them back.
     */
    public String verifyOtp(String rawEmail, String otpCode) {
        String normalizedEmail = emailValidator.normalizeAndValidate(rawEmail);
        if (otpCode == null || !otpCode.trim().matches("^\\d{6}$")) {
            throw new BusinessException("Mã OTP phải gồm đúng 6 chữ số", HttpStatus.BAD_REQUEST, "INVALID_OTP_FORMAT");
        }
        String trimmedCode = otpCode.trim();

        Optional<OtpEntity> opt = otpRepository
                .findTopByEmailAndPurposeAndVerifiedFalseAndInvalidatedAtIsNullOrderByCreatedAtDescIdDesc(
                        normalizedEmail,
                        PURPOSE_LOGIN
                );

        if (opt.isEmpty()) {
            throw new BusinessException(
                    "Không tìm thấy mã OTP nào đang chờ xác thực cho email này. Vui lòng bấm gửi mã mới.",
                    HttpStatus.NOT_FOUND,
                    "OTP_NOT_FOUND"
            );
        }

        OtpEntity entity = opt.get();

        if (Boolean.TRUE.equals(otpRepository.isExpiredByDbClock(entity.getId()))) {
            throw new BusinessException(
                    "Mã OTP đã hết hạn (quá " + expirationMinutes + " phút). Vui lòng yêu cầu mã mới.",
                    HttpStatus.BAD_REQUEST,
                    "OTP_EXPIRED"
            );
        }

        if (entity.getAttempts() >= entity.getMaxAttempts()) {
            throw new BusinessException(
                    "Bạn đã nhập sai quá số lần cho phép (" + entity.getMaxAttempts() + " lần). Mã này đã bị vô hiệu hóa.",
                    HttpStatus.BAD_REQUEST,
                    "MAX_ATTEMPTS_EXCEEDED"
            );
        }

        String expectedHmac = computeOtpHmac(normalizedEmail, entity.getPurpose(), entity.getChallengeNonce(), trimmedCode);
        boolean matches = MessageDigest.isEqual(
                expectedHmac.getBytes(StandardCharsets.UTF_8),
                entity.getOtpHash().getBytes(StandardCharsets.UTF_8)
        );

        if (!matches) {
            int updatedAttempts = otpAttemptService.recordFailedAttempt(entity.getId());
            if (updatedAttempts < 0 || updatedAttempts >= entity.getMaxAttempts()) {
                throw new BusinessException(
                        "Bạn đã nhập sai quá số lần cho phép (" + entity.getMaxAttempts() + " lần). Mã này đã bị vô hiệu hóa.",
                        HttpStatus.BAD_REQUEST,
                        "MAX_ATTEMPTS_EXCEEDED"
                );
            }
            int remaining = entity.getMaxAttempts() - updatedAttempts;
            throw new BusinessException(
                    "Mã OTP không chính xác. Bạn còn " + remaining + " lần thử.",
                    HttpStatus.BAD_REQUEST,
                    "OTP_MISMATCH"
            );
        }

        boolean consumed = otpAttemptService.consumeAtomically(entity.getId(), expectedHmac);
        if (!consumed) {
            throw new BusinessException(
                    "Mã OTP đã được sử dụng, hết hạn hoặc bị thay thế. Vui lòng yêu cầu mã mới.",
                    HttpStatus.BAD_REQUEST,
                    "OTP_INVALID_OR_CONSUMED"
            );
        }

        return normalizedEmail;
    }
}
