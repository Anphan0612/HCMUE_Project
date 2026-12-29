package vn.edu.hcmue.nckh.admin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

/**
 * Pure JDK 21 cryptographic helper for RFC 6238 TOTP, RFC 4648 Base32,
 * AES-256-GCM secret encryption at rest (with optional userId AAD binding),
 * and keyed HMAC-SHA256 recovery codes.
 * Zero external MFA dependencies.
 */
@Service
public class TotpCryptoService {

    public static final int TOTP_PERIOD_SECONDS = 30;
    public static final int TOTP_DIGITS = 6;
    public static final int RECOVERY_CODE_COUNT = 8;

    private static final Logger log = LoggerFactory.getLogger(TotpCryptoService.class);
    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final char[] RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final String CIPHER_PREFIX = "v1:";
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int SECRET_BYTES = 20; // 160-bit TOTP key per RFC 4226/6238

    private final SecureRandom secureRandom = new SecureRandom();
    private final String issuer;
    private final byte[] aesKeyBytes;
    private final byte[] recoveryHmacKeyBytes;

    public TotpCryptoService(
            @Value("${app.mfa.issuer:HCMUE-NCKH}") String issuer,
            @Value("${app.mfa.encryption-key:}") String encryptionKey,
            @Value("${app.mfa.recovery-hmac-secret:}") String recoveryHmacSecret,
            @Value("${app.jwt.secret}") String jwtSecretFallback
    ) {
        this(issuer, encryptionKey, recoveryHmacSecret, jwtSecretFallback, false);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public TotpCryptoService(
            @Value("${app.mfa.issuer:HCMUE-NCKH}") String issuer,
            @Value("${app.mfa.encryption-key:}") String encryptionKey,
            @Value("${app.mfa.recovery-hmac-secret:}") String recoveryHmacSecret,
            @Value("${app.jwt.secret}") String jwtSecretFallback,
            @Value("${app.mfa.require-dedicated-keys:false}") boolean requireDedicatedKeys
    ) {
        boolean encBlank = isBlank(encryptionKey);
        boolean hmacBlank = isBlank(recoveryHmacSecret);
        if (requireDedicatedKeys && (encBlank || hmacBlank)) {
            throw new IllegalStateException(
                    "APP_MFA_ENCRYPTION_KEY and APP_MFA_RECOVERY_HMAC_SECRET must be explicitly configured when require-dedicated-keys is enabled"
            );
        }
        if (encBlank || hmacBlank) {
            log.warn("Using JWT_SECRET fallback for unset MFA key(s); set dedicated APP_MFA_ENCRYPTION_KEY and APP_MFA_RECOVERY_HMAC_SECRET for staging/prod admin provisioning.");
        }
        String effectiveEncKey = encBlank ? jwtSecretFallback : encryptionKey;
        String effectiveHmacKey = hmacBlank ? jwtSecretFallback : recoveryHmacSecret;
        if (isBlank(effectiveEncKey) || isBlank(effectiveHmacKey)) {
            throw new IllegalStateException("MFA encryption and recovery HMAC keys must be configured");
        }
        this.issuer = isBlank(issuer) ? "HCMUE-NCKH" : issuer.trim();
        this.aesKeyBytes = sha256("HCMUE-MFA-AES-V1|" + effectiveEncKey);
        this.recoveryHmacKeyBytes = sha256("HCMUE-MFA-RECOVERY-KEY-V1|" + effectiveHmacKey);
    }

    public String getIssuer() {
        return issuer;
    }

    public String generateBase32Secret() {
        byte[] bytes = new byte[SECRET_BYTES];
        secureRandom.nextBytes(bytes);
        return encodeBase32(bytes);
    }

    public String buildOtpAuthUri(String accountEmail, String base32Secret) {
        String encodedIssuer = encodeUriComponent(issuer);
        String encodedLabel = encodeUriComponent(issuer + ":" + accountEmail);
        return "otpauth://totp/" + encodedLabel
                + "?secret=" + base32Secret
                + "&issuer=" + encodedIssuer
                + "&algorithm=SHA1"
                + "&digits=" + TOTP_DIGITS
                + "&period=" + TOTP_PERIOD_SECONDS;
    }

    public String computeTotpCode(String base32Secret, long timeStep) {
        byte[] key = decodeBase32(base32Secret);
        return computeTotpCode(key, timeStep);
    }

    String computeTotpCode(byte[] rawKey, long timeStep) {
        byte[] counter = ByteBuffer.allocate(8).putLong(timeStep).array();
        byte[] hmac = hmac("HmacSHA1", rawKey, counter);
        int offset = hmac[hmac.length - 1] & 0x0F;
        int binary = ((hmac[offset] & 0x7F) << 24)
                | ((hmac[offset + 1] & 0xFF) << 16)
                | ((hmac[offset + 2] & 0xFF) << 8)
                | (hmac[offset + 3] & 0xFF);
        int otp = binary % 1_000_000;
        return String.format("%0" + TOTP_DIGITS + "d", otp);
    }

    /**
     * Verifies a 6-digit ASCII TOTP code against epoch seconds with ±skewSteps tolerance.
     * Uses constant-time comparison and retains the highest matched time step for replay protection.
     */
    public OptionalLong verifyTotp(String base32Secret, String candidateCode, long epochSeconds, int skewSteps) {
        if (candidateCode == null) {
            return OptionalLong.empty();
        }
        String normalized = candidateCode.trim().replaceAll("\\s+", "");
        if (normalized.length() != TOTP_DIGITS || !isAsciiDigits(normalized)) {
            return OptionalLong.empty();
        }

        byte[] rawKey = decodeBase32(base32Secret);
        byte[] candidateBytes = normalized.getBytes(StandardCharsets.UTF_8);
        long currentStep = Math.floorDiv(epochSeconds, TOTP_PERIOD_SECONDS);

        OptionalLong matchedStep = OptionalLong.empty();
        for (int delta = -skewSteps; delta <= skewSteps; delta++) {
            long step = currentStep + delta;
            if (step < 0) {
                continue;
            }
            byte[] expectedBytes = computeTotpCode(rawKey, step).getBytes(StandardCharsets.UTF_8);
            if (MessageDigest.isEqual(expectedBytes, candidateBytes)) {
                matchedStep = OptionalLong.of(step);
            }
        }
        return matchedStep;
    }

    public String encryptSecret(String plaintextBase32) {
        return encryptSecret(plaintextBase32, null);
    }

    public String encryptSecret(String plaintextBase32, Long userId) {
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKeyBytes, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            if (userId != null) {
                cipher.updateAAD(("HCMUE-MFA-USER:" + userId).getBytes(StandardCharsets.UTF_8));
            }
            byte[] ciphertext = cipher.doFinal(plaintextBase32.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);
            return CIPHER_PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Unable to encrypt MFA secret", ex);
        }
    }

    public String decryptSecret(String storedCiphertext) {
        return decryptSecret(storedCiphertext, null);
    }

    public String decryptSecret(String storedCiphertext, Long userId) {
        if (storedCiphertext == null || !storedCiphertext.startsWith(CIPHER_PREFIX)) {
            throw new IllegalStateException("Unsupported MFA ciphertext format");
        }
        try {
            byte[] combined = Base64.getDecoder().decode(storedCiphertext.substring(CIPHER_PREFIX.length()));
            if (combined.length <= GCM_IV_BYTES + 16) {
                throw new IllegalStateException("Truncated MFA ciphertext");
            }
            byte[] iv = new byte[GCM_IV_BYTES];
            byte[] ciphertext = new byte[combined.length - GCM_IV_BYTES];
            System.arraycopy(combined, 0, iv, 0, GCM_IV_BYTES);
            System.arraycopy(combined, GCM_IV_BYTES, ciphertext, 0, ciphertext.length);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKeyBytes, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            if (userId != null) {
                cipher.updateAAD(("HCMUE-MFA-USER:" + userId).getBytes(StandardCharsets.UTF_8));
            }
            byte[] plaintext = cipher.doFinal(ciphertext);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("Unable to decrypt MFA secret", ex);
        }
    }

    public List<String> generateRecoveryCodes() {
        List<String> codes = new ArrayList<>(RECOVERY_CODE_COUNT);
        while (codes.size() < RECOVERY_CODE_COUNT) {
            StringBuilder sb = new StringBuilder(9);
            for (int i = 0; i < 8; i++) {
                if (i == 4) {
                    sb.append('-');
                }
                sb.append(RECOVERY_ALPHABET[secureRandom.nextInt(RECOVERY_ALPHABET.length)]);
            }
            String candidate = sb.toString();
            if (!codes.contains(candidate)) {
                codes.add(candidate);
            }
        }
        return codes;
    }

    public String normalizeRecoveryCode(String rawCode) {
        if (rawCode == null) {
            return "";
        }
        return rawCode.trim().toUpperCase(Locale.ROOT).replace("-", "").replaceAll("\\s+", "");
    }

    public String hashRecoveryCode(Long userId, String rawCode) {
        String normalized = normalizeRecoveryCode(rawCode);
        String payload = "HCMUE-RECOVERY-V1|" + userId + "|" + normalized;
        byte[] digest = hmac("HmacSHA256", recoveryHmacKeyBytes, payload.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    public static String encodeBase32(byte[] data) {
        if (data == null || data.length == 0) {
            return "";
        }
        StringBuilder out = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                int index = (buffer >> (bitsLeft - 5)) & 0x1F;
                out.append(BASE32_ALPHABET.charAt(index));
                bitsLeft -= 5;
            }
        }
        if (bitsLeft > 0) {
            int index = (buffer << (5 - bitsLeft)) & 0x1F;
            out.append(BASE32_ALPHABET.charAt(index));
        }
        return out.toString();
    }

    public static byte[] decodeBase32(String encoded) {
        if (encoded == null) {
            throw new IllegalArgumentException("Base32 input must not be null");
        }
        String cleaned = encoded.trim().toUpperCase(Locale.ROOT).replace("=", "").replaceAll("\\s+", "");
        if (cleaned.isEmpty()) {
            return new byte[0];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream((cleaned.length() * 5) / 8);
        int buffer = 0;
        int bitsLeft = 0;
        for (int i = 0; i < cleaned.length(); i++) {
            int val = BASE32_ALPHABET.indexOf(cleaned.charAt(i));
            if (val < 0) {
                throw new IllegalArgumentException("Invalid Base32 character");
            }
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out.write((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return out.toByteArray();
    }

    private static boolean isAsciiDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static byte[] hmac(String algorithm, byte[] key, byte[] payload) {
        try {
            Mac mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(key, algorithm));
            return mac.doFinal(payload);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC calculation failed", ex);
        }
    }

    private static String encodeUriComponent(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
