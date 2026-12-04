package vn.edu.hcmue.nckh.auth.otp;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "otps")
public class OtpEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String email;

    @Column(nullable = false, length = 32)
    private String purpose = "LOGIN";

    @Column(name = "challenge_nonce", nullable = false, length = 64)
    private String challengeNonce = "";

    @Column(nullable = false)
    private String otpHash;

    @Column(nullable = false)
    private Integer attempts = 0;

    @Column(nullable = false)
    private Integer maxAttempts = 3;

    @Column(nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private Boolean verified = false;

    @Column(name = "invalidated_at")
    private Instant invalidatedAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public OtpEntity() {}

    public OtpEntity(String email, String purpose, String challengeNonce, String otpHash, Instant expiresAt, int maxAttempts) {
        this.email = email;
        this.purpose = purpose;
        this.challengeNonce = challengeNonce;
        this.otpHash = otpHash;
        this.expiresAt = expiresAt;
        this.attempts = 0;
        this.maxAttempts = maxAttempts;
        this.verified = false;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPurpose() { return purpose; }
    public void setPurpose(String purpose) { this.purpose = purpose; }
    public String getChallengeNonce() { return challengeNonce; }
    public void setChallengeNonce(String challengeNonce) { this.challengeNonce = challengeNonce; }
    public String getOtpHash() { return otpHash; }
    public void setOtpHash(String otpHash) { this.otpHash = otpHash; }
    public Integer getAttempts() { return attempts; }
    public void setAttempts(Integer attempts) { this.attempts = attempts; }
    public Integer getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(Integer maxAttempts) { this.maxAttempts = maxAttempts; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public Boolean getVerified() { return verified; }
    public void setVerified(Boolean verified) { this.verified = verified; }
    public Instant getInvalidatedAt() { return invalidatedAt; }
    public void setInvalidatedAt(Instant invalidatedAt) { this.invalidatedAt = invalidatedAt; }
    public Instant getConsumedAt() { return consumedAt; }
    public void setConsumedAt(Instant consumedAt) { this.consumedAt = consumedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
