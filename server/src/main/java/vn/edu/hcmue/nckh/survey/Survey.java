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

    @Column(nullable = false, updatable = false)
    private Long pricePerResponse; // P

    @Column(nullable = false, updatable = false)
    private Long rewardPerResponse; // R

    @Column(name = "platform_fee_per_response", updatable = false)
    private Long platformFeePerResponse; // F = P - R

    @Column(nullable = false, updatable = false)
    private Long totalBudget;

    @Column(name = "pricing_config_id", updatable = false)
    private Long pricingConfigId;

    @Column(name = "pricing_config_version", updatable = false)
    private Integer pricingConfigVersion;

    @Column(name = "pricing_tier", length = 8, updatable = false)
    private String pricingTier;

    @Column(name = "reward_rate_bps_snapshot", updatable = false)
    private Integer rewardRateBpsSnapshot;

    @Column(name = "pricing_snapshot_at", updatable = false)
    private Instant pricingSnapshotAt;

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
    public Long getPlatformFeePerResponse() { return platformFeePerResponse; }
    public void setPlatformFeePerResponse(Long platformFeePerResponse) { this.platformFeePerResponse = platformFeePerResponse; }
    public Long getTotalBudget() { return totalBudget; }
    public void setTotalBudget(Long totalBudget) { this.totalBudget = totalBudget; }
    public Long getPricingConfigId() { return pricingConfigId; }
    public void setPricingConfigId(Long pricingConfigId) { this.pricingConfigId = pricingConfigId; }
    public Integer getPricingConfigVersion() { return pricingConfigVersion; }
    public void setPricingConfigVersion(Integer pricingConfigVersion) { this.pricingConfigVersion = pricingConfigVersion; }
    public String getPricingTier() { return pricingTier; }
    public void setPricingTier(String pricingTier) { this.pricingTier = pricingTier; }
    public Integer getRewardRateBpsSnapshot() { return rewardRateBpsSnapshot; }
    public void setRewardRateBpsSnapshot(Integer rewardRateBpsSnapshot) { this.rewardRateBpsSnapshot = rewardRateBpsSnapshot; }
    public Instant getPricingSnapshotAt() { return pricingSnapshotAt; }
    public void setPricingSnapshotAt(Instant pricingSnapshotAt) { this.pricingSnapshotAt = pricingSnapshotAt; }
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
