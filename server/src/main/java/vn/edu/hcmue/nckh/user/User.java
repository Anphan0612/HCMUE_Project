package vn.edu.hcmue.nckh.user;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String fullName;

    private String mssv;
    private Integer batch;
    private Integer academicYear;
    private String facultyName;

    @Column(name = "major_name", length = 255)
    private String majorName;

    @Column(name = "advisor_name", length = 255)
    private String advisorName;

    @Column(name = "profile_self_declared", nullable = false)
    private boolean profileSelfDeclared = true;

    @Column(nullable = false)
    private String role = "STUDENT";

    @Column(nullable = false)
    private Integer trustLevel = 0;

    @Column(name = "account_status", nullable = false, length = 32)
    private String accountStatus = "ACTIVE";

    @Column(name = "locked_at")
    private Instant lockedAt;

    @Column(name = "lock_reason", length = 500)
    private String lockReason;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    public User() {}

    public User(String email, String fullName, String mssv, Integer batch, Integer academicYear, String facultyName) {
        this.email = email;
        this.fullName = fullName;
        this.mssv = mssv;
        this.batch = batch;
        this.academicYear = academicYear;
        this.facultyName = facultyName;
        this.profileSelfDeclared = true;
        this.role = "STUDENT";
        this.trustLevel = 1;
        this.accountStatus = "ACTIVE";
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    // Getters and Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public String getMssv() { return mssv; }
    public void setMssv(String mssv) { this.mssv = mssv; }
    public Integer getBatch() { return batch; }
    public void setBatch(Integer batch) { this.batch = batch; }
    public Integer getAcademicYear() { return academicYear; }
    public void setAcademicYear(Integer academicYear) { this.academicYear = academicYear; }
    public String getFacultyName() { return facultyName; }
    public void setFacultyName(String facultyName) { this.facultyName = facultyName; }
    public String getMajorName() { return majorName; }
    public void setMajorName(String majorName) { this.majorName = majorName; }
    public String getAdvisorName() { return advisorName; }
    public void setAdvisorName(String advisorName) { this.advisorName = advisorName; }
    public boolean isProfileSelfDeclared() { return profileSelfDeclared; }
    public void setProfileSelfDeclared(boolean profileSelfDeclared) { this.profileSelfDeclared = profileSelfDeclared; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public Integer getTrustLevel() { return trustLevel; }
    public void setTrustLevel(Integer trustLevel) { this.trustLevel = trustLevel; }
    public String getAccountStatus() { return accountStatus; }
    public void setAccountStatus(String accountStatus) { this.accountStatus = accountStatus; }
    public Instant getLockedAt() { return lockedAt; }
    public void setLockedAt(Instant lockedAt) { this.lockedAt = lockedAt; }
    public String getLockReason() { return lockReason; }
    public void setLockReason(String lockReason) { this.lockReason = lockReason; }
    public boolean isAccountActive() { return "ACTIVE".equalsIgnoreCase(this.accountStatus); }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
