package vn.edu.hcmue.nckh.auth;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.auth.otp.OtpEntity;
import vn.edu.hcmue.nckh.auth.otp.OtpRepository;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Isolated transaction helper so OTP creation, failed delivery cleanup,
 * failed attempt increments, and atomic consumption commit independently
 * of business exceptions and external SMTP I/O.
 */
@Service
public class OtpAttemptService {

    private final OtpRepository otpRepository;

    public OtpAttemptService(OtpRepository otpRepository) {
        this.otpRepository = otpRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public OtpEntity createChallenge(
            String normalizedEmail,
            String purpose,
            String challengeNonce,
            String otpHmac,
            int expirationMinutes,
            int maxAttempts,
            int hourlySendLimit
    ) {
        Instant oneHourAgo = Instant.now().minus(1, ChronoUnit.HOURS);
        long recentCount = otpRepository.countByEmailAndPurposeAndCreatedAtAfter(normalizedEmail, purpose, oneHourAgo);
        if (recentCount >= hourlySendLimit) {
            return null;
        }

        otpRepository.invalidateActiveChallenges(normalizedEmail, purpose);

        Instant expiresAt = Instant.now().plus(expirationMinutes, ChronoUnit.MINUTES);
        OtpEntity entity = new OtpEntity(normalizedEmail, purpose, challengeNonce, otpHmac, expiresAt, maxAttempts);
        return otpRepository.saveAndFlush(entity);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void discardUndeliveredChallenge(Long otpId) {
        otpRepository.deleteById(otpId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int recordFailedAttempt(Long otpId) {
        int updated = otpRepository.incrementAttemptsAtomically(otpId);
        if (updated == 0) {
            return -1;
        }
        return otpRepository.findById(otpId)
                .map(OtpEntity::getAttempts)
                .orElse(-1);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean consumeAtomically(Long otpId, String expectedHmac) {
        return otpRepository.consumeAtomically(otpId, expectedHmac) == 1;
    }
}
