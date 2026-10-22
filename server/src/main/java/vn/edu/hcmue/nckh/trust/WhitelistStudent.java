package vn.edu.hcmue.nckh.trust;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "whitelist_students")
public class WhitelistStudent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String mssv;

    @Column(nullable = false)
    private String fullName;

    @Column(nullable = false)
    private String faculty;

    @Column(nullable = false)
    private String major;

    @Column(nullable = false)
    private String status = "studying"; // studying, graduated, suspended

    @Column(nullable = false)
    private Integer academicYear = 1;

    private String notes;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public WhitelistStudent() {}

    public WhitelistStudent(String mssv, String fullName, String faculty, String major, String status, Integer academicYear, String notes) {
        this.mssv = mssv;
        this.fullName = fullName;
        this.faculty = faculty;
        this.major = major;
        this.status = status;
        this.academicYear = academicYear;
        this.notes = notes;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getMssv() { return mssv; }
    public void setMssv(String mssv) { this.mssv = mssv; }
    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public String getFaculty() { return faculty; }
    public void setFaculty(String faculty) { this.faculty = faculty; }
    public String getMajor() { return major; }
    public void setMajor(String major) { this.major = major; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getAcademicYear() { return academicYear; }
    public void setAcademicYear(Integer academicYear) { this.academicYear = academicYear; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
