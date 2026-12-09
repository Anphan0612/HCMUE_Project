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
    public static final String VERIFICATION_FAILED_CODE = "OTP_VERIFICATION_FAILED";
    public static final String VERIFICATION_FAILED_MESSAGE =
            "Mã OTP không hợp lệ hoặc đã hết hạn. Vui lòng kiểm tra lại hoặc yêu cầu mã mới.";

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String DUMMY_NONCE = "00000000-0000-0000-0000-000000000000";
    private static final byte[] DUMMY_HMAC_BYTES =
            "0000000000000000000000000000000000000000000000000000000000000000".getBytes(StandardCharsets.UTF_8);

    private final OtpRepository otpRepository;
    private final OtpAttemptService otpAttemptService;
    private final MailService mailService;
    private final StudentEmailValidator emailValidator;
    private final SecureRandom secureRandom = new SecureRandom();

    private final byte[] hmacKeyBytes;
    private final int expirationMinutes;
    private final int maxAttempts;
    private final int resendCooldownSeconds;
    private final int hourlySendLimit;
    private final int ipHourlySendLimit;
    private final int ipVerifyLimit15m;
    private final int globalHourlySendLimit;

    public OtpService(
            OtpRepository otpRepository,
            OtpAttemptService otpAttemptService,
            MailService mailService,
            StudentEmailValidator emailValidator,
            @Value("${app.otp.hmac-secret:${app.jwt.secret}}") String hmacSecret,
            @Value("${app.otp.expiration-minutes:5}") int expirationMinutes,
            @Value("${app.otp.max-attempts:3}") int maxAttempts,
            @Value("${app.otp.resend-cooldown-seconds:60}") int resendCooldownSeconds,
            @Value("${app.otp.hourly-send-limit:5}") int hourlySendLimit,
            @Value("${app.otp.ip-hourly-send-limit:15}") int ipHourlySendLimit,
            @Value("${app.otp.ip-verify-limit-15m:20}") int ipVerifyLimit15m,
            @Value("${app.otp.global-hourly-send-limit:200}") int globalHourlySendLimit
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
        this.resendCooldownSeconds = resendCooldownSeconds;
        this.hourlySendLimit = hourlySendLimit;
        this.ipHourlySendLimit = ipHourlySendLimit;
        this.ipVerifyLimit15m = ipVerifyLimit15m;
        this.globalHourlySendLimit = globalHourlySendLimit;
    }

    public int getExpirationSeconds() {
        return expirationMinutes * 60;
    }

    public int getResendCooldownSeconds() {
        return resendCooldownSeconds;
    }

    String computeOtpHmac(String normalizedEmail, String purpose, String challengeNonce, String otpCode) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(hmacKeyBytes, HMAC_ALGORITHM));
            String payload = "HCMUE-OTP-V1|"
                    + purpose.length() + ":" + purpose + "|"
                    + normalizedEmail.length() + ":" + normalizedEmail + "|"
                    + challengeNonce.length() + ":" + challengeNonce + "|"
                    + otpCode;
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Unable to compute OTP HMAC", ex);
        }
    }

    public String generateAndSendOtp(String rawEmail) {
        return generateAndSendOtp(rawEmail, ClientIpResolver.UNKNOWN_IP);
    }

    /**
     * Generates a single-use CSPRNG OTP under tiered PostgreSQL rate limits and advisory locks,
     * invalidates prior active codes, and dispatches email outside any open DB transaction.
     * Fails closed if SMTP delivery fails.
     */
    public String generateAndSendOtp(String rawEmail, String clientIp) {
        String normalizedEmail = emailValidator.normalizeAndValidate(rawEmail);

        // Fail closed before mutating DB if recipient allowlist or SMTP config is invalid
        mailService.assertDeliveryAllowed(normalizedEmail);

        String otpCode = String.format("%06d", secureRandom.nextInt(1_000_000));
        String challengeNonce = UUID.randomUUID().toString();
        String otpHmac = computeOtpHmac(normalizedEmail, PURPOSE_LOGIN, challengeNonce, otpCode);

        OtpAttemptService.ChallengeCreationResult result = otpAttemptService.createChallenge(
                normalizedEmail,
                PURPOSE_LOGIN,
                clientIp,
                challengeNonce,
                otpHmac,
                expirationMinutes,
                maxAttempts,
                resendCooldownSeconds,
                hourlySendLimit,
                ipHourlySendLimit,
                globalHourlySendLimit
        );

        if (!result.isCreated()) {
            throw buildRateLimitException(result.rejection());
        }

        try {
            mailService.sendOtpMail(normalizedEmail, otpCode, expirationMinutes);
            return normalizedEmail;
        } catch (RuntimeException ex) {
            // Fail closed: invalidate undelivered challenge so it can never be guessed or used
            otpAttemptService.discardUndeliveredChallenge(result.otpId(), result.emailSendEventId());
            throw ex;
        }
    }

    public String verifyOtp(String rawEmail, String otpCode) {
        return verifyOtp(rawEmail, otpCode, ClientIpResolver.UNKNOWN_IP);
    }

    /**
     * Verifies and atomically consumes an OTP using DB server time (clock_timestamp()).
     * Enforces per-IP verify rate limits and returns a uniform error response across all
     * challenge failure paths to prevent account/challenge enumeration.
     */
    public String verifyOtp(String rawEmail, String otpCode, String clientIp) {
        String normalizedEmail = emailValidator.normalizeAndValidate(rawEmail);
        if (otpCode == null || !otpCode.trim().matches("^\\d{6}$")) {
            throw new BusinessException("Mã OTP phải gồm đúng 6 chữ số", HttpStatus.BAD_REQUEST, "INVALID_OTP_FORMAT");
        }
        String trimmedCode = otpCode.trim();

        boolean allowed = otpAttemptService.checkAndRecordVerifyRateLimit(clientIp, ipVerifyLimit15m);
        if (!allowed) {
            throw new BusinessException(
                    "Bạn đã thử xác thực quá nhiều lần từ địa chỉ này. Vui lòng thử lại sau ít phút.",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "RATE_LIMIT_EXCEEDED"
            );
        }

        Optional<OtpEntity> opt = otpRepository
                .findTopByEmailAndPurposeAndVerifiedFalseAndInvalidatedAtIsNullOrderByCreatedAtDescIdDesc(
                        normalizedEmail,
                        PURPOSE_LOGIN
                );

        if (opt.isEmpty()) {
            performDummyHmacComparison(normalizedEmail, trimmedCode);
            throw uniformVerificationFailed();
        }

        OtpEntity entity = opt.get();

        if (Boolean.TRUE.equals(otpRepository.isExpiredByDbClock(entity.getId()))
                || entity.getAttempts() >= entity.getMaxAttempts()) {
            performDummyHmacComparison(normalizedEmail, trimmedCode);
            throw uniformVerificationFailed();
        }

        String expectedHmac = computeOtpHmac(normalizedEmail, entity.getPurpose(), entity.getChallengeNonce(), trimmedCode);
        boolean matches = MessageDigest.isEqual(
                expectedHmac.getBytes(StandardCharsets.UTF_8),
                entity.getOtpHash().getBytes(StandardCharsets.UTF_8)
        );

        if (!matches) {
            otpAttemptService.recordFailedAttempt(entity.getId());
            throw uniformVerificationFailed();
        }

        boolean consumed = otpAttemptService.consumeAtomically(entity.getId(), expectedHmac);
        if (!consumed) {
            throw uniformVerificationFailed();
        }

        return normalizedEmail;
    }

    private void performDummyHmacComparison(String normalizedEmail, String trimmedCode) {
        String dummy = computeOtpHmac(normalizedEmail, PURPOSE_LOGIN, DUMMY_NONCE, trimmedCode);
        MessageDigest.isEqual(dummy.getBytes(StandardCharsets.UTF_8), DUMMY_HMAC_BYTES);
    }

    private BusinessException uniformVerificationFailed() {
        return new BusinessException(
                VERIFICATION_FAILED_MESSAGE,
                HttpStatus.BAD_REQUEST,
                VERIFICATION_FAILED_CODE
        );
    }

    private BusinessException buildRateLimitException(OtpAttemptService.LimitRejection rejection) {
        String message = switch (rejection) {
            case EMAIL_COOLDOWN -> "Vui lòng chờ " + resendCooldownSeconds + " giây trước khi yêu cầu gửi lại mã OTP.";
            case EMAIL_HOURLY -> "Bạn đã yêu cầu gửi mã quá " + hourlySendLimit + " lần trong 1 giờ qua. Vui lòng thử lại sau.";
            case IP_HOURLY -> "Địa chỉ mạng của bạn đã gửi quá nhiều yêu cầu OTP trong 1 giờ qua. Vui lòng thử lại sau.";
            case GLOBAL_HOURLY -> "Hệ thống gửi OTP đang tạm đạt giới hạn lưu lượng. Vui lòng thử lại sau ít phút.";
            case NONE -> "Yêu cầu vượt quá giới hạn cho phép. Vui lòng thử lại sau.";
        };
        return new BusinessException(message, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT_EXCEEDED");
    }
}
