package vn.edu.hcmue.nckh.auth.otp;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface OtpRepository extends JpaRepository<OtpEntity, Long> {
    Optional<OtpEntity> findTopByEmailAndVerifiedFalseOrderByCreatedAtDesc(String email);
    List<OtpEntity> findAllByEmailAndCreatedAtAfter(String email, Instant after);
}
