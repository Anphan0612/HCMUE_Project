package vn.edu.hcmue.nckh.auth.otp;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface OtpRepository extends JpaRepository<OtpEntity, Long> {

    Optional<OtpEntity> findTopByEmailAndPurposeAndVerifiedFalseAndInvalidatedAtIsNullOrderByCreatedAtDescIdDesc(
            String email,
            String purpose
    );

    long countByEmailAndPurposeAndCreatedAtAfter(String email, String purpose, Instant after);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE otps
            SET invalidated_at = clock_timestamp()
            WHERE email = :email
              AND purpose = :purpose
              AND verified = false
              AND invalidated_at IS NULL
            """, nativeQuery = true)
    int invalidateActiveChallenges(@Param("email") String email, @Param("purpose") String purpose);

    @Query(value = """
            SELECT CASE WHEN expires_at <= clock_timestamp() THEN true ELSE false END
            FROM otps
            WHERE id = :id
            """, nativeQuery = true)
    Boolean isExpiredByDbClock(@Param("id") Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE otps
            SET attempts = attempts + 1
            WHERE id = :id
              AND verified = false
              AND invalidated_at IS NULL
              AND expires_at > clock_timestamp()
              AND attempts < max_attempts
            """, nativeQuery = true)
    int incrementAttemptsAtomically(@Param("id") Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE otps
            SET verified = true,
                consumed_at = clock_timestamp(),
                attempts = attempts + 1
            WHERE id = :id
              AND otp_hash = :otpHash
              AND verified = false
              AND invalidated_at IS NULL
              AND expires_at > clock_timestamp()
              AND attempts < max_attempts
            """, nativeQuery = true)
    int consumeAtomically(@Param("id") Long id, @Param("otpHash") String otpHash);
}
