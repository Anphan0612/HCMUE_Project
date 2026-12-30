package vn.edu.hcmue.nckh.survey;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "surveys")
public class Survey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long creatorId;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(nullable = false, length = 1000)
    private String externalFormUrl;

    @Column(nullable = false)
    private Integer durationMinutes = 5;

    @Column(nullable = false)
    private Integer targetResponses;

    @Column(nullable = false)
    private Integer currentResponses = 0;

    @Column(nullable = false)
    private Long pricePerResponse; // P

    @Column(nullable = false)
    private Long rewardPerResponse; // R (mặc định 60% P)

    @Column(nullable = false)
    private Long totalBudget;

    @Column(nullable = false)
    private String status = "ACTIVE"; // ACTIVE, PAUSED, COMPLETED, CLOSED

    private String targetFaculty;
    private Integer targetBatch;
    @JsonIgnore
    private String secretCompletionCode;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    public Survey() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getCreatorId() { return creatorId; }
    public void setCreatorId(Long creatorId) { this.creatorId = creatorId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getExternalFormUrl() { return externalFormUrl; }
    public void setExternalFormUrl(String externalFormUrl) { this.externalFormUrl = externalFormUrl; }
    public Integer getDurationMinutes() { return durationMinutes; }
    public void setDurationMinutes(Integer durationMinutes) { this.durationMinutes = durationMinutes; }
    public Integer getTargetResponses() { return targetResponses; }
    public void setTargetResponses(Integer targetResponses) { this.targetResponses = targetResponses; }
    public Integer getCurrentResponses() { return currentResponses; }
    public void setCurrentResponses(Integer currentResponses) { this.currentResponses = currentResponses; }
    public Long getPricePerResponse() { return pricePerResponse; }
    public void setPricePerResponse(Long pricePerResponse) { this.pricePerResponse = pricePerResponse; }
    public Long getRewardPerResponse() { return rewardPerResponse; }
    public void setRewardPerResponse(Long rewardPerResponse) { this.rewardPerResponse = rewardPerResponse; }
    public Long getTotalBudget() { return totalBudget; }
    public void setTotalBudget(Long totalBudget) { this.totalBudget = totalBudget; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getTargetFaculty() { return targetFaculty; }
    public void setTargetFaculty(String targetFaculty) { this.targetFaculty = targetFaculty; }
    public Integer getTargetBatch() { return targetBatch; }
    public void setTargetBatch(Integer targetBatch) { this.targetBatch = targetBatch; }
    public String getSecretCompletionCode() { return secretCompletionCode; }
    public void setSecretCompletionCode(String secretCompletionCode) { this.secretCompletionCode = secretCompletionCode; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
