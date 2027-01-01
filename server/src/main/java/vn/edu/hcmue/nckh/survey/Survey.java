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

    @Column(name = "research_group_id")
    private Long researchGroupId;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "research_purpose", columnDefinition = "TEXT")
    private String researchPurpose;

    @Column(name = "consent_text", columnDefinition = "TEXT")
    private String consentText;

    @Column(nullable = false, length = 1000)
    private String externalFormUrl;

    @Column(nullable = false)
    private Integer durationMinutes = 5;

    @Column(nullable = false)
    private Integer targetResponses;

    @Column(nullable = false)
    private Integer currentResponses = 0;

    // Editable only while status = 'DRAFT'; locked unconditionally by DB trigger trg_surveys_immutable_pricing_after_draft
    @Column(nullable = false)
    private Long pricePerResponse; // P

    @Column(nullable = false)
    private Long rewardPerResponse; // R

    @Column(name = "platform_fee_per_response")
    private Long platformFeePerResponse; // F = P - R

    @Column(nullable = false)
    private Long totalBudget;

    @Column(name = "pricing_config_id")
    private Long pricingConfigId;

    @Column(name = "pricing_config_version")
    private Integer pricingConfigVersion;

    @Column(name = "pricing_tier", length = 8)
    private String pricingTier;

    @Column(name = "reward_rate_bps_snapshot")
    private Integer rewardRateBpsSnapshot;

    @Column(name = "pricing_snapshot_at")
    private Instant pricingSnapshotAt;

    @Column(nullable = false)
    private String status = "DRAFT"; // DRAFT, PENDING_APPROVAL, ACTIVE, PAUSED, COMPLETED, CLOSED, REJECTED, CANCELLED

    private String targetFaculty;

    @Column(name = "target_major", length = 255)
    private String targetMajor;

    @Column(name = "target_academic_year")
    private Integer targetAcademicYear;

    private Integer targetBatch;

    @Column(name = "deadline_at")
    private Instant deadlineAt;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "quote_confirmed_at")
    private Instant quoteConfirmedAt;

    @Column(name = "quote_confirmed_budget_vnd")
    private Long quoteConfirmedBudgetVnd;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "paused_at")
    private Instant pausedAt;

    @Column(name = "resumed_at")
    private Instant resumedAt;

    @Column(name = "deadline_extended_at")
    private Instant deadlineExtendedAt;

    @Column(name = "deadline_extension_count", nullable = false)
    private Integer deadlineExtensionCount = 0;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "approved_by")
    private Long approvedBy;

    @Column(name = "approval_note", length = 500)
    private String approvalNote;

    @Column(name = "approval_idempotency_key", length = 128)
    private String approvalIdempotencyKey;

    @Column(name = "approval_hold_id")
    private Long approvalHoldId;

    @Column(name = "approval_journal_id")
    private Long approvalJournalId;

    @Column(name = "rejected_at")
    private Instant rejectedAt;

    @Column(name = "rejected_by")
    private Long rejectedBy;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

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
    public Long getResearchGroupId() { return researchGroupId; }
    public void setResearchGroupId(Long researchGroupId) { this.researchGroupId = researchGroupId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getResearchPurpose() { return researchPurpose; }
    public void setResearchPurpose(String researchPurpose) { this.researchPurpose = researchPurpose; }
    public String getConsentText() { return consentText; }
    public void setConsentText(String consentText) { this.consentText = consentText; }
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
    public String getTargetMajor() { return targetMajor; }
    public void setTargetMajor(String targetMajor) { this.targetMajor = targetMajor; }
    public Integer getTargetAcademicYear() { return targetAcademicYear; }
    public void setTargetAcademicYear(Integer targetAcademicYear) { this.targetAcademicYear = targetAcademicYear; }
    public Integer getTargetBatch() { return targetBatch; }
    public void setTargetBatch(Integer targetBatch) { this.targetBatch = targetBatch; }
    public Instant getDeadlineAt() { return deadlineAt; }
    public void setDeadlineAt(Instant deadlineAt) { this.deadlineAt = deadlineAt; }
    public Instant getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(Instant submittedAt) { this.submittedAt = submittedAt; }
    public Instant getQuoteConfirmedAt() { return quoteConfirmedAt; }
    public void setQuoteConfirmedAt(Instant quoteConfirmedAt) { this.quoteConfirmedAt = quoteConfirmedAt; }
    public Long getQuoteConfirmedBudgetVnd() { return quoteConfirmedBudgetVnd; }
    public void setQuoteConfirmedBudgetVnd(Long quoteConfirmedBudgetVnd) { this.quoteConfirmedBudgetVnd = quoteConfirmedBudgetVnd; }
    public Instant getCancelledAt() { return cancelledAt; }
    public void setCancelledAt(Instant cancelledAt) { this.cancelledAt = cancelledAt; }
    public Instant getPausedAt() { return pausedAt; }
    public void setPausedAt(Instant pausedAt) { this.pausedAt = pausedAt; }
    public Instant getResumedAt() { return resumedAt; }
    public void setResumedAt(Instant resumedAt) { this.resumedAt = resumedAt; }
    public Instant getDeadlineExtendedAt() { return deadlineExtendedAt; }
    public void setDeadlineExtendedAt(Instant deadlineExtendedAt) { this.deadlineExtendedAt = deadlineExtendedAt; }
    public Integer getDeadlineExtensionCount() { return deadlineExtensionCount; }
    public void setDeadlineExtensionCount(Integer deadlineExtensionCount) { this.deadlineExtensionCount = deadlineExtensionCount; }
    public Instant getApprovedAt() { return approvedAt; }
    public void setApprovedAt(Instant approvedAt) { this.approvedAt = approvedAt; }
    public Long getApprovedBy() { return approvedBy; }
    public void setApprovedBy(Long approvedBy) { this.approvedBy = approvedBy; }
    public String getApprovalNote() { return approvalNote; }
    public void setApprovalNote(String approvalNote) { this.approvalNote = approvalNote; }
    public String getApprovalIdempotencyKey() { return approvalIdempotencyKey; }
    public void setApprovalIdempotencyKey(String approvalIdempotencyKey) { this.approvalIdempotencyKey = approvalIdempotencyKey; }
    public Long getApprovalHoldId() { return approvalHoldId; }
    public void setApprovalHoldId(Long approvalHoldId) { this.approvalHoldId = approvalHoldId; }
    public Long getApprovalJournalId() { return approvalJournalId; }
    public void setApprovalJournalId(Long approvalJournalId) { this.approvalJournalId = approvalJournalId; }
    public Instant getRejectedAt() { return rejectedAt; }
    public void setRejectedAt(Instant rejectedAt) { this.rejectedAt = rejectedAt; }
    public Long getRejectedBy() { return rejectedBy; }
    public void setRejectedBy(Long rejectedBy) { this.rejectedBy = rejectedBy; }
    public String getRejectionReason() { return rejectionReason; }
    public void setRejectionReason(String rejectionReason) { this.rejectionReason = rejectionReason; }
    public String getSecretCompletionCode() { return secretCompletionCode; }
    public void setSecretCompletionCode(String secretCompletionCode) { this.secretCompletionCode = secretCompletionCode; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
