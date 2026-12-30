package vn.edu.hcmue.nckh.admin;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for TotpCryptoService using independent RFC 6238 Appendix B SHA-1 test vectors
 * (secret = ASCII "12345678901234567890", Base32 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ").
 */
class TotpCryptoServiceTest {

    private static final String RFC6238_BASE32_SECRET =
            TotpCryptoService.encodeBase32("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    private final TotpCryptoService crypto = new TotpCryptoService(
            "HCMUE-NCKH",
            "unit-test-aes-key-never-use-in-prod-1234567890",
            "unit-test-recovery-hmac-key-never-use-in-prod-987",
            "fallback-secret"
    );

    @Test
    void matchesRfc6238AppendixBSha1VectorsTruncatedTo6Digits() {
        // RFC 6238 Appendix B (8-digit SHA-1 values mod 10^6):
        // T=59 -> 94287082 => 287082
        // T=1111111109 -> 07081804 => 081804
        // T=1111111111 -> 14050471 => 050471
        // T=1234567890 -> 89005924 => 005924
        // T=2000000000 -> 69279037 => 279037
        assertThat(crypto.computeTotpCode(RFC6238_BASE32_SECRET, 59L / 30L)).isEqualTo("287082");
        assertThat(crypto.computeTotpCode(RFC6238_BASE32_SECRET, 1111111109L / 30L)).isEqualTo("081804");
        assertThat(crypto.computeTotpCode(RFC6238_BASE32_SECRET, 1111111111L / 30L)).isEqualTo("050471");
        assertThat(crypto.computeTotpCode(RFC6238_BASE32_SECRET, 1234567890L / 30L)).isEqualTo("005924");
        assertThat(crypto.computeTotpCode(RFC6238_BASE32_SECRET, 2000000000L / 30L)).isEqualTo("279037");
    }

    @Test
    void verifyTotpHonorsSkewAndRejectsInvalidCodes() {
        String codeAt1111111109 = "081804";
        long exactStep = 1111111109L / 30L;

        OptionalLong matchedExact = crypto.verifyTotp(RFC6238_BASE32_SECRET, codeAt1111111109, 1111111109L, 1);
        assertThat(matchedExact).isPresent().hasValue(exactStep);

        OptionalLong matchedNextWindow = crypto.verifyTotp(RFC6238_BASE32_SECRET, codeAt1111111109, 1111111109L + 30L, 1);
        assertThat(matchedNextWindow).isPresent().hasValue(exactStep);

        assertThat(crypto.verifyTotp(RFC6238_BASE32_SECRET, codeAt1111111109, 1111111109L + 90L, 1)).isEmpty();
        assertThat(crypto.verifyTotp(RFC6238_BASE32_SECRET, "12ab56", 1111111109L, 1)).isEmpty();
        assertThat(crypto.verifyTotp(RFC6238_BASE32_SECRET, "12345", 1111111109L, 1)).isEmpty();
        // Reject non-ASCII Unicode digits (Arabic-Indic zero)
        assertThat(crypto.verifyTotp(RFC6238_BASE32_SECRET, "\u0660\u0668\u0661\u0668\u0660\u0664", 1111111109L, 1)).isEmpty();
    }

    @Test
    void aes256GcmEncryptDecryptRoundTripsAndDetectsTampering() {
        String secret = crypto.generateBase32Secret();
        String ciphertext1 = crypto.encryptSecret(secret, 42L);
        String ciphertext2 = crypto.encryptSecret(secret, 42L);

        assertThat(ciphertext1).startsWith("v1:").doesNotContain(secret);
        assertThat(ciphertext1).isNotEqualTo(ciphertext2); // random IV per encryption
        assertThat(crypto.decryptSecret(ciphertext1, 42L)).isEqualTo(secret);
        assertThat(crypto.decryptSecret(ciphertext2, 42L)).isEqualTo(secret);

        // Reject cross-user ciphertext swap (AAD binding)
        assertThatThrownBy(() -> crypto.decryptSecret(ciphertext1, 99L))
                .isInstanceOf(IllegalStateException.class);

        // Flip last character of base64 payload to ensure GCM authentication rejects tampering
        char last = ciphertext1.charAt(ciphertext1.length() - 1);
        String tampered = ciphertext1.substring(0, ciphertext1.length() - 1) + (last == 'A' ? 'B' : 'A');
        assertThatThrownBy(() -> crypto.decryptSecret(tampered, 42L))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void dedicatedKeysRequiredFailsClosedWhenBlank() {
        assertThatThrownBy(() -> new TotpCryptoService("HCMUE-NCKH", "", "valid-hmac-key", "jwt-fallback", true))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TotpCryptoService("HCMUE-NCKH", "valid-enc-key", "", "jwt-fallback", true))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void base32RoundTripAndInvalidInputRejection() {
        byte[] sample = new byte[]{1, 2, 3, 4, 5, (byte) 0xFF, 0x00, 0x7F};
        String encoded = TotpCryptoService.encodeBase32(sample);
        assertThat(TotpCryptoService.decodeBase32(encoded)).isEqualTo(sample);
        assertThat(TotpCryptoService.decodeBase32(encoded.toLowerCase())).isEqualTo(sample);
        assertThatThrownBy(() -> TotpCryptoService.decodeBase32("INVALID!0189"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void recoveryCodesAreUniqueFormattedAndBoundToUserId() {
        List<String> codes = crypto.generateRecoveryCodes();
        assertThat(codes).hasSize(TotpCryptoService.RECOVERY_CODE_COUNT);
        assertThat(new HashSet<>(codes)).hasSize(TotpCryptoService.RECOVERY_CODE_COUNT);
        for (String code : codes) {
            assertThat(code).matches("^[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$");
        }

        String sample = codes.getFirst();
        String hashUser1 = crypto.hashRecoveryCode(1L, sample);
        String hashUser1Lower = crypto.hashRecoveryCode(1L, sample.toLowerCase().replace("-", " "));
        String hashUser2 = crypto.hashRecoveryCode(2L, sample);

        assertThat(hashUser1).hasSize(64).isEqualTo(hashUser1Lower).isNotEqualTo(hashUser2);
    }
}
