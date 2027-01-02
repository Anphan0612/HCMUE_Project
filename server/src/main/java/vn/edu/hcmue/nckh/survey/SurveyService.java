package vn.edu.hcmue.nckh.survey;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.admin.AuditLogService;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.common.exception.GlobalExceptionHandler;
import vn.edu.hcmue.nckh.pricing.PricingConfigService;
import vn.edu.hcmue.nckh.pricing.PricingQuote;
import vn.edu.hcmue.nckh.survey.dto.CreateSurveyRequest;
import vn.edu.hcmue.nckh.survey.dto.ExtendSurveyDeadlineRequest;
import vn.edu.hcmue.nckh.survey.dto.SubmitSurveyForApprovalRequest;
import vn.edu.hcmue.nckh.user.ResearchGroup;
import vn.edu.hcmue.nckh.user.ResearchGroupRepository;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;
import vn.edu.hcmue.nckh.wallet.WalletService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
public class SurveyService {

    private static final String PRICING_WRITE_LOCK_KEY = "hcmue_pricing_config_write";

    private final SurveyRepository surveyRepository;
    private final WalletService walletService;
    private final PricingConfigService pricingConfigService;
    private final ResearchGroupRepository researchGroupRepository;
    private final UserRepository userRepository;
    private final ExternalFormUrlValidator externalFormUrlValidator;
    private final AuditLogService auditLogService;
    private final AttemptExpiryService attemptExpiryService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public SurveyService(
            SurveyRepository surveyRepository,
            WalletService walletService,
            PricingConfigService pricingConfigService,
            ResearchGroupRepository researchGroupRepository,
            UserRepository userRepository,
            ExternalFormUrlValidator externalFormUrlValidator,
            AuditLogService auditLogService,
            AttemptExpiryService attemptExpiryService,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper
    ) {
        this.surveyRepository = surveyRepository;
        this.walletService = walletService;
        this.pricingConfigService = pricingConfigService;
        this.researchGroupRepository = researchGroupRepository;
        this.userRepository = userRepository;
        this.externalFormUrlValidator = externalFormUrlValidator;
        this.auditLogService = auditLogService;
        this.attemptExpiryService = attemptExpiryService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public List<Survey> getActiveSurveys() {
        return surveyRepository.findAllByStatusOrderByCreatedAtDesc("ACTIVE");
    }

    public List<Survey> getSurveysByCreator(Long creatorId) {
        return surveyRepository.findAllByCreatorIdOrderByUpdatedAtDescIdDesc(creatorId);
    }

    public Survey getById(Long id) {
        return surveyRepository.findById(id)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));
    }

    @Transactional
    public Survey createSurvey(Long creatorId, CreateSurveyRequest request) {
        return createSurvey(creatorId, request, "unknown");
    }

    /**
     * Creates a survey strictly in DRAFT status (J0: no wallet hold, never auto-published).
     * Atomic budget hold + transition to ACTIVE is performed only on independent Admin approval (S3-04).
     */
    @Transactional
    public Survey createSurvey(Long creatorId, CreateSurveyRequest request, String clientIp) {
        String title = SurveyValidationRules.validateTitle(request.title());
        String description = SurveyValidationRules.validateOptionalText(
                request.description(), SurveyValidationRules.DESCRIPTION_MAX, "Mô tả khảo sát", "INVALID_SURVEY_DESCRIPTION");
        String researchPurpose = SurveyValidationRules.validateOptionalText(
                request.researchPurpose(), SurveyValidationRules.PURPOSE_MAX, "Mục đích nghiên cứu", "MISSING_RESEARCH_PURPOSE");
        String consentText = SurveyValidationRules.validateOptionalText(
                request.consentText(), SurveyValidationRules.CONSENT_MAX, "Nội dung đồng ý tham gia", "MISSING_CONSENT_TEXT");
        String externalFormUrl = externalFormUrlValidator.validateAndNormalize(request.externalFormUrl());
        String targetFaculty = SurveyValidationRules.validateOptionalText(
                request.targetFaculty(), SurveyValidationRules.TARGET_TEXT_MAX, "Khoa mục tiêu", "INVALID_TARGET_FIELD");
        String targetMajor = SurveyValidationRules.validateOptionalText(
                request.targetMajor(), SurveyValidationRules.TARGET_TEXT_MAX, "Ngành mục tiêu", "INVALID_TARGET_FIELD");
        Integer targetAcademicYear = SurveyValidationRules.validateTargetAcademicYear(request.targetAcademicYear());
        Integer targetBatch = SurveyValidationRules.validateTargetBatch(request.targetBatch());
        Long researchGroupId = verifyOptionalOwnedGroup(creatorId, request.researchGroupId());

        PricingQuote quote = pricingConfigService.quoteForActiveConfig(
                request.durationMinutes(),
                request.targetResponses()
        );

        Instant opNow = getDbNow();
        SurveyValidationRules.validateOptionalDeadline(request.deadlineAt(), opNow);

        Survey survey = new Survey();
        survey.setCreatorId(creatorId);
        survey.setResearchGroupId(researchGroupId);
        survey.setTitle(title);
        survey.setDescription(description);
        survey.setResearchPurpose(researchPurpose);
        survey.setConsentText(consentText);
        survey.setExternalFormUrl(externalFormUrl);
        survey.setDurationMinutes(request.durationMinutes());
        survey.setTargetResponses(request.targetResponses());
        survey.setCurrentResponses(0);
        applyQuoteSnapshot(survey, quote, opNow);
        survey.setStatus("DRAFT");
        survey.setTargetFaculty(targetFaculty);
        survey.setTargetMajor(targetMajor);
        survey.setTargetAcademicYear(targetAcademicYear);
        survey.setTargetBatch(targetBatch);
        survey.setDeadlineAt(request.deadlineAt());
        survey.setSecretCompletionCode(
                SurveyValidationRules.resolveOrGenerateCompletionCode(request.secretCompletionCode())
        );
        survey.setCreatedAt(opNow);
        survey.setUpdatedAt(opNow);

        Survey saved = surveyRepository.saveAndFlush(survey);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", saved.getId());
        meta.put("status", saved.getStatus());
        meta.put("pricingConfigVersion", saved.getPricingConfigVersion());
        meta.put("pricingTier", saved.getPricingTier());
        meta.put("totalBudget", saved.getTotalBudget());
        meta.put("targetResponses", saved.getTargetResponses());
        meta.put("durationMinutes", saved.getDurationMinutes());
        meta.put("researchGroupId", saved.getResearchGroupId());
        auditLogService.record(
                "SURVEY_DRAFT_CREATED",
                creatorId,
                creatorId,
                "Survey draft created (no budget held)",
                clientIp,
                toJson(meta)
        );

        return saved;
    }

    /**
     * Owner-only edit allowed strictly while status is DRAFT.
     * Re-quotes pricing snapshot under the currently active pricing version.
     */
    @Transactional
    public Survey updateDraft(Long surveyId, Long actorUserId, CreateSurveyRequest request, String clientIp) {
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));

        requireSurveyOwner(survey, actorUserId);

        if (!"DRAFT".equals(survey.getStatus())) {
            throw new BusinessException(
                    "Chỉ có thể chỉnh sửa khảo sát khi đang ở trạng thái Bản nháp (DRAFT).",
                    HttpStatus.CONFLICT,
                    "SURVEY_NOT_EDITABLE"
            );
        }

        String title = SurveyValidationRules.validateTitle(request.title());
        String description = SurveyValidationRules.validateOptionalText(
                request.description(), SurveyValidationRules.DESCRIPTION_MAX, "Mô tả khảo sát", "INVALID_SURVEY_DESCRIPTION");
        String researchPurpose = SurveyValidationRules.validateOptionalText(
                request.researchPurpose(), SurveyValidationRules.PURPOSE_MAX, "Mục đích nghiên cứu", "MISSING_RESEARCH_PURPOSE");
        String consentText = SurveyValidationRules.validateOptionalText(
                request.consentText(), SurveyValidationRules.CONSENT_MAX, "Nội dung đồng ý tham gia", "MISSING_CONSENT_TEXT");
        String externalFormUrl = externalFormUrlValidator.validateAndNormalize(request.externalFormUrl());
        String targetFaculty = SurveyValidationRules.validateOptionalText(
                request.targetFaculty(), SurveyValidationRules.TARGET_TEXT_MAX, "Khoa mục tiêu", "INVALID_TARGET_FIELD");
        String targetMajor = SurveyValidationRules.validateOptionalText(
                request.targetMajor(), SurveyValidationRules.TARGET_TEXT_MAX, "Ngành mục tiêu", "INVALID_TARGET_FIELD");
        Integer targetAcademicYear = SurveyValidationRules.validateTargetAcademicYear(request.targetAcademicYear());
        Integer targetBatch = SurveyValidationRules.validateTargetBatch(request.targetBatch());
        Long researchGroupId = verifyOptionalOwnedGroup(actorUserId, request.researchGroupId());

        PricingQuote quote = pricingConfigService.quoteForActiveConfig(
                request.durationMinutes(),
                request.targetResponses()
        );

        Instant opNow = getDbNow();
        SurveyValidationRules.validateOptionalDeadline(request.deadlineAt(), opNow);

        survey.setResearchGroupId(researchGroupId);
        survey.setTitle(title);
        survey.setDescription(description);
        survey.setResearchPurpose(researchPurpose);
        survey.setConsentText(consentText);
        survey.setExternalFormUrl(externalFormUrl);
        survey.setDurationMinutes(request.durationMinutes());
        survey.setTargetResponses(request.targetResponses());
        applyQuoteSnapshot(survey, quote, opNow);
        survey.setTargetFaculty(targetFaculty);
        survey.setTargetMajor(targetMajor);
        survey.setTargetAcademicYear(targetAcademicYear);
        survey.setTargetBatch(targetBatch);
        survey.setDeadlineAt(request.deadlineAt());
        if (SurveyValidationRules.trimToNull(request.secretCompletionCode()) != null) {
            survey.setSecretCompletionCode(
                    SurveyValidationRules.resolveOrGenerateCompletionCode(request.secretCompletionCode())
            );
        }
        survey.setUpdatedAt(opNow);

        Survey saved = surveyRepository.saveAndFlush(survey);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", saved.getId());
        meta.put("status", saved.getStatus());
        meta.put("pricingConfigVersion", saved.getPricingConfigVersion());
        meta.put("pricingTier", saved.getPricingTier());
        meta.put("totalBudget", saved.getTotalBudget());
        meta.put("targetResponses", saved.getTargetResponses());
        meta.put("durationMinutes", saved.getDurationMinutes());
        meta.put("researchGroupId", saved.getResearchGroupId());
        auditLogService.record(
                "SURVEY_DRAFT_UPDATED",
                actorUserId,
                actorUserId,
                "Survey draft updated",
                clientIp,
                toJson(meta)
        );

        return saved;
    }

    /**
     * Submits a complete DRAFT for Admin review (DRAFT -> PENDING_APPROVAL, J0).
     * Requires explicit confirmation of the current pricing config version and total VND hold amount.
     * Locks pricing snapshot immutably (enforced at DB level by trg_surveys_immutable_pricing_after_draft).
     */
    @Transactional
    public Survey submitForApproval(
            Long surveyId,
            Long actorUserId,
            SubmitSurveyForApprovalRequest request,
            String clientIp
    ) {
        // Shared advisory lock serializes submission against PricingConfigService.updateActiveConfig
        acquireSharedPricingReadLock();

        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));

        requireSurveyOwner(survey, actorUserId);

        if (!"DRAFT".equals(survey.getStatus())) {
            throw new BusinessException(
                    "Chỉ có thể gửi duyệt khảo sát đang ở trạng thái Bản nháp (DRAFT).",
                    HttpStatus.CONFLICT,
                    "SURVEY_NOT_DRAFT"
            );
        }

        if (!Boolean.TRUE.equals(request.consentDisclaimerConfirmed())) {
            throw new BusinessException(
                    "Vui lòng xác nhận thông tin nghiên cứu, nội dung đồng ý và số tiền cần tạm giữ trước khi gửi duyệt.",
                    HttpStatus.BAD_REQUEST,
                    "CONSENT_CONFIRMATION_REQUIRED"
            );
        }

        SurveyValidationRules.validateTitle(survey.getTitle());
        String normalizedUrl = externalFormUrlValidator.validateAndNormalize(survey.getExternalFormUrl());
        String purpose = SurveyValidationRules.requireResearchPurposeForSubmission(survey.getResearchPurpose());
        String consent = SurveyValidationRules.requireConsentTextForSubmission(survey.getConsentText());
        verifyOptionalOwnedGroup(actorUserId, survey.getResearchGroupId());

        Instant opNow = getDbNow();
        SurveyValidationRules.validateOptionalDeadline(survey.getDeadlineAt(), opNow);

        PricingQuote quote = pricingConfigService.quoteForActiveConfig(
                survey.getDurationMinutes(),
                survey.getTargetResponses()
        );

        if (!Objects.equals(request.confirmedPricingConfigVersion(), quote.pricingConfigVersion())
                || !Objects.equals(request.confirmedTotalBudgetVnd(), quote.totalBudget())) {
            throw new BusinessException(
                    "Báo giá hiện hành đã thay đổi (v" + quote.pricingConfigVersion()
                            + ", tổng tạm giữ " + quote.totalBudget()
                            + "đ). Vui lòng xem lại báo giá mới trước khi xác nhận gửi duyệt.",
                    HttpStatus.CONFLICT,
                    "QUOTE_CHANGED"
            );
        }

        survey.setExternalFormUrl(normalizedUrl);
        survey.setResearchPurpose(purpose);
        survey.setConsentText(consent);
        applyQuoteSnapshot(survey, quote, opNow);
        survey.setSubmittedAt(opNow);
        survey.setQuoteConfirmedAt(opNow);
        survey.setQuoteConfirmedBudgetVnd(quote.totalBudget());
        survey.setUpdatedAt(opNow);
        survey.setStatus("PENDING_APPROVAL");

        Survey saved = surveyRepository.saveAndFlush(survey);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", saved.getId());
        meta.put("fromStatus", "DRAFT");
        meta.put("toStatus", "PENDING_APPROVAL");
        meta.put("pricingConfigVersion", saved.getPricingConfigVersion());
        meta.put("pricingTier", saved.getPricingTier());
        meta.put("pricePerResponse", saved.getPricePerResponse());
        meta.put("rewardPerResponse", saved.getRewardPerResponse());
        meta.put("platformFeePerResponse", saved.getPlatformFeePerResponse());
        meta.put("totalBudget", saved.getTotalBudget());
        meta.put("targetResponses", saved.getTargetResponses());
        meta.put("durationMinutes", saved.getDurationMinutes());
        auditLogService.record(
                "SURVEY_SUBMITTED_FOR_APPROVAL",
                actorUserId,
                actorUserId,
                "Survey submitted for admin review with confirmed quote",
                clientIp,
                toJson(meta)
        );

        return saved;
    }

    /**
     * Owner-only cancellation while survey is DRAFT or PENDING_APPROVAL (no wallet hold exists yet).
     */
    @Transactional
    public Survey cancelSurvey(Long surveyId, Long actorUserId, String clientIp) {
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));

        requireSurveyOwner(survey, actorUserId);

        String previousStatus = survey.getStatus();
        if (!"DRAFT".equals(previousStatus) && !"PENDING_APPROVAL".equals(previousStatus)) {
            throw new BusinessException(
                    "Chỉ có thể hủy khảo sát khi đang ở trạng thái Bản nháp (DRAFT) hoặc Chờ duyệt (PENDING_APPROVAL).",
                    HttpStatus.CONFLICT,
                    "SURVEY_CANNOT_BE_CANCELLED"
            );
        }

        Instant opNow = getDbNow();
        survey.setStatus("CANCELLED");
        survey.setCancelledAt(opNow);
        survey.setUpdatedAt(opNow);

        Survey saved = surveyRepository.saveAndFlush(survey);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", saved.getId());
        meta.put("fromStatus", previousStatus);
        meta.put("toStatus", "CANCELLED");
        auditLogService.record(
                "SURVEY_CANCELLED",
                actorUserId,
                actorUserId,
                "Survey cancelled by owner before budget hold",
                clientIp,
                toJson(meta)
        );

        return saved;
    }

    /**
     * Owner-only pause (ACTIVE -> PAUSED, J0: no wallet/hold mutation).
     * Blocks catalog visibility and new submissions until resumed.
     */
    @Transactional
    public Survey pauseSurvey(Long surveyId, Long actorUserId, String clientIp) {
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));

        requireSurveyOwner(survey, actorUserId);

        if (!"ACTIVE".equals(survey.getStatus())) {
            throw new BusinessException(
                    "Chỉ có thể tạm dừng khảo sát khi đang ở trạng thái Đang mở (ACTIVE).",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_NOT_ACTIVE
            );
        }

        Instant opNow = getDbNow();
        if (survey.getDeadlineAt() != null && !survey.getDeadlineAt().isAfter(opNow)) {
            throw new BusinessException(
                    "Khảo sát đã quá hạn chót thu thập nên không thể tạm dừng.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_DEADLINE_PASSED
            );
        }
        if (survey.getCurrentResponses() >= survey.getTargetResponses()) {
            throw new BusinessException(
                    "Khảo sát đã thu thập đủ số lượng mẫu yêu cầu.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_FULL
            );
        }

        survey.setStatus("PAUSED");
        survey.setPausedAt(opNow);
        survey.setUpdatedAt(opNow);
        Survey saved = surveyRepository.saveAndFlush(survey);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", saved.getId());
        meta.put("fromStatus", "ACTIVE");
        meta.put("toStatus", "PAUSED");
        meta.put("currentResponses", saved.getCurrentResponses());
        meta.put("targetResponses", saved.getTargetResponses());
        auditLogService.record(
                "SURVEY_PAUSED",
                actorUserId,
                actorUserId,
                "Survey paused by owner (J0)",
                clientIp,
                toJson(meta)
        );

        return saved;
    }

    /**
     * Owner-only resume (PAUSED -> ACTIVE, J0: verifies active backing hold >= P without mutating it).
     */
    @Transactional
    public Survey resumeSurvey(Long surveyId, Long actorUserId, String clientIp) {
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));

        requireSurveyOwner(survey, actorUserId);

        if (!"PAUSED".equals(survey.getStatus())) {
            throw new BusinessException(
                    "Chỉ có thể mở lại khảo sát khi đang ở trạng thái Tạm dừng (PAUSED).",
                    HttpStatus.CONFLICT,
                    "SURVEY_NOT_PAUSED"
            );
        }

        Instant opNow = getDbNow();
        if (survey.getDeadlineAt() != null && !survey.getDeadlineAt().isAfter(opNow)) {
            throw new BusinessException(
                    "Khảo sát đã quá hạn chót thu thập nên không thể mở lại.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_DEADLINE_PASSED
            );
        }
        if (survey.getCurrentResponses() >= survey.getTargetResponses()) {
            throw new BusinessException(
                    "Khảo sát đã thu thập đủ số lượng mẫu yêu cầu.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_FULL
            );
        }

        requireActiveHoldForSlot(survey);

        survey.setStatus("ACTIVE");
        survey.setResumedAt(opNow);
        survey.setUpdatedAt(opNow);
        Survey saved = surveyRepository.saveAndFlush(survey);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", saved.getId());
        meta.put("fromStatus", "PAUSED");
        meta.put("toStatus", "ACTIVE");
        meta.put("currentResponses", saved.getCurrentResponses());
        meta.put("targetResponses", saved.getTargetResponses());
        auditLogService.record(
                "SURVEY_RESUMED",
                actorUserId,
                actorUserId,
                "Survey resumed by owner (J0)",
                clientIp,
                toJson(meta)
        );

        return saved;
    }

    /**
     * Owner-only deadline extension for ACTIVE or PAUSED surveys (J0).
     * Never modifies pricing snapshot, targetResponses, totalBudget, or held budget.
     */
    @Transactional
    public Survey extendDeadline(
            Long surveyId,
            Long actorUserId,
            ExtendSurveyDeadlineRequest request,
            String clientIp
    ) {
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));

        requireSurveyOwner(survey, actorUserId);

        if (request != null && !request.unknownFields().isEmpty()) {
            String field = GlobalExceptionHandler.sanitizeFieldName(request.unknownFields().get(0));
            throw new BusinessException(
                    "Trường '" + field + "' không được hỗ trợ khi gia hạn hạn chót (không thể thay đổi giá, số mẫu hoặc ngân sách).",
                    HttpStatus.BAD_REQUEST,
                    "UNSUPPORTED_FIELD"
            );
        }

        if (!"ACTIVE".equals(survey.getStatus()) && !"PAUSED".equals(survey.getStatus())) {
            throw new BusinessException(
                    "Chỉ có thể gia hạn hạn chót khi khảo sát đang ở trạng thái Đang mở (ACTIVE) hoặc Tạm dừng (PAUSED).",
                    HttpStatus.CONFLICT,
                    "SURVEY_NOT_EXTENDABLE"
            );
        }

        Instant opNow = getDbNow();
        if (survey.getDeadlineAt() != null && !survey.getDeadlineAt().isAfter(opNow)) {
            throw new BusinessException(
                    "Khảo sát đã quá hạn chót thu thập nên không thể gia hạn.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_DEADLINE_PASSED
            );
        }
        if (survey.getCurrentResponses() >= survey.getTargetResponses()) {
            throw new BusinessException(
                    "Khảo sát đã thu thập đủ số lượng mẫu yêu cầu nên không thể gia hạn.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_FULL
            );
        }

        Instant rawNewDeadlineAt = request == null ? null : request.newDeadlineAt();
        if (rawNewDeadlineAt == null) {
            throw new BusinessException(
                    "Vui lòng chọn hạn chót mới hợp lệ.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_DEADLINE"
            );
        }
        // Align to PostgreSQL TIMESTAMPTZ microsecond precision so sub-microsecond noise
        // cannot masquerade as a later deadline than the persisted value.
        Instant newDeadlineAt = rawNewDeadlineAt.truncatedTo(ChronoUnit.MICROS);
        if (survey.getDeadlineAt() != null
                && !newDeadlineAt.isAfter(survey.getDeadlineAt().truncatedTo(ChronoUnit.MICROS))) {
            throw new BusinessException(
                    "Hạn chót mới phải sau hạn chót hiện tại.",
                    HttpStatus.BAD_REQUEST,
                    "NEW_DEADLINE_MUST_BE_LATER"
            );
        }
        SurveyValidationRules.validateOptionalDeadline(newDeadlineAt, opNow);

        String trimmedReason = request.reason() == null ? null : request.reason().trim();
        if (trimmedReason != null && trimmedReason.isEmpty()) {
            trimmedReason = null;
        }
        if (trimmedReason != null && trimmedReason.length() > 500) {
            throw new BusinessException(
                    "Lý do gia hạn không được vượt quá 500 ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }

        requireActiveHoldForSlot(survey);

        Instant previousDeadlineAt = survey.getDeadlineAt();
        int nextCount = (survey.getDeadlineExtensionCount() == null ? 0 : survey.getDeadlineExtensionCount()) + 1;
        survey.setDeadlineAt(newDeadlineAt);
        survey.setDeadlineExtendedAt(opNow);
        survey.setDeadlineExtensionCount(nextCount);
        survey.setUpdatedAt(opNow);
        Survey saved = surveyRepository.saveAndFlush(survey);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", saved.getId());
        meta.put("status", saved.getStatus());
        meta.put("previousDeadlineAt", previousDeadlineAt == null ? null : previousDeadlineAt.toString());
        meta.put("newDeadlineAt", newDeadlineAt.toString());
        meta.put("deadlineExtensionCount", nextCount);
        meta.put("pricingConfigVersion", saved.getPricingConfigVersion());
        meta.put("pricePerResponse", saved.getPricePerResponse());
        meta.put("rewardPerResponse", saved.getRewardPerResponse());
        meta.put("targetResponses", saved.getTargetResponses());
        meta.put("totalBudget", saved.getTotalBudget());
        auditLogService.record(
                "SURVEY_DEADLINE_EXTENDED",
                actorUserId,
                actorUserId,
                trimmedReason != null ? trimmedReason : "Survey deadline extended by owner (J0)",
                clientIp,
                toJson(meta)
        );

        return saved;
    }

    private void requireActiveHoldForSlot(Survey survey) {
        Long holdId = survey.getApprovalHoldId();
        if (holdId == null) {
            throw new BusinessException(
                    "Khảo sát chưa có khoản tạm giữ ngân sách hợp lệ.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_CONFIGURED"
            );
        }
        // Lock ONLY wallet_holds (FOR UPDATE OF wh) while verifying creator wallet ownership
        // to preserve canonical lock order: surveys -> wallet_holds (subsequence of surveys -> wallets -> wallet_holds).
        long[] holdState = jdbcTemplate.query(
                """
                SELECT wh.remaining_vnd, CASE WHEN wh.status = 'ACTIVE' THEN 1 ELSE 0 END
                FROM wallet_holds wh
                JOIN wallets w ON w.id = wh.wallet_id AND w.user_id = ? AND w.book_code = 'SIMULATED'
                WHERE wh.id = ? AND wh.book_code = 'SIMULATED' AND wh.survey_id = ?
                FOR UPDATE OF wh
                """,
                rs -> rs.next() ? new long[] { rs.getLong(1), rs.getLong(2) } : null,
                survey.getCreatorId(),
                holdId,
                survey.getId()
        );
        if (holdState == null || holdState[1] != 1L) {
            throw new BusinessException(
                    "Khoản tạm giữ ngân sách của khảo sát không còn hiệu lực.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_ACTIVE"
            );
        }
        if (holdState[0] < survey.getPricePerResponse()) {
            throw new BusinessException(
                    "Số dư tạm giữ của khảo sát không đủ cho lượt phản hồi tiếp theo.",
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_SURVEY_HOLD"
            );
        }
    }

    @Transactional
    public void submitSurveyResponse(Long surveyId, Long studentId, String completionCode, int durationSeconds) {
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));

        User student = userRepository.findById(studentId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy người dùng", HttpStatus.NOT_FOUND, "USER_NOT_FOUND"));

        Instant opNow = getDbNow().truncatedTo(ChronoUnit.MICROS);
        // Release overdue attempts on this locked survey first so remaining_vnd and slot counts are consistent (S4-01 B-01)
        attemptExpiryService.expireOverdueForLockedSurvey(survey, opNow);

        Integer otherActiveAttemptsObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attempts WHERE survey_id = ? AND student_id <> ? AND state = 'ATT_STARTED' AND expires_at > ?",
                Integer.class,
                surveyId,
                studentId,
                Timestamp.from(opNow)
        );
        Integer inFlightSubmissionsObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM submissions WHERE survey_id = ? AND status IN ('PENDING', 'MANUAL_REVIEW', 'REJECTED', 'DISPUTED')",
                Integer.class,
                surveyId
        );
        int otherActiveAttempts = otherActiveAttemptsObj == null ? 0 : otherActiveAttemptsObj;
        int inFlightSubmissions = inFlightSubmissionsObj == null ? 0 : inFlightSubmissionsObj;
        int otherInFlightSlots = otherActiveAttempts + inFlightSubmissions;
        SurveyEligibilityResult eligibility = SurveyEligibilityEvaluator.evaluate(survey, student, opNow, otherInFlightSlots);

        if (!"ACTIVE".equalsIgnoreCase(survey.getStatus())) {
            throw new BusinessException(
                    "Khảo sát này hiện không ở trạng thái đang mở nên không thể nhận phản hồi mới.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_NOT_ACTIVE
            );
        }

        if (eligibility.ownSurvey()) {
            throw new BusinessException(
                    "Chủ sở hữu khảo sát không thể tự tham gia khảo sát của chính mình.",
                    HttpStatus.FORBIDDEN,
                    SurveyEligibilityEvaluator.BLOCK_OWN_SURVEY
            );
        }

        if (eligibility.deadlinePassed()) {
            throw new BusinessException(
                    "Khảo sát đã quá hạn chót thu thập phản hồi.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_DEADLINE_PASSED
            );
        }

        if (eligibility.remainingSlots() <= 0) {
            throw new BusinessException(
                    "Khảo sát đã thu thập đủ số lượng mẫu yêu cầu.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_FULL
            );
        }

        if (!eligibility.eligibleByProfile()) {
            String message = eligibility.eligibilityReasons().isEmpty()
                    ? "Hồ sơ tự khai của bạn chưa đáp ứng điều kiện đối tượng của khảo sát."
                    : String.join(" ", eligibility.eligibilityReasons());
            throw new BusinessException(
                    message,
                    HttpStatus.FORBIDDEN,
                    eligibility.participationBlockReason()
            );
        }

        // Chống gian lận: Kiểm tra thời gian làm tối thiểu 50% thời lượng ước tính (FR-30)
        int minDurationSeconds = (survey.getDurationMinutes() * 60) / 2;
        if (durationSeconds < minDurationSeconds) {
            throw new BusinessException("Thời gian làm khảo sát quá nhanh (" + durationSeconds + "s so với tối thiểu " + minDurationSeconds + "s). Nghi ngờ trả lời ẩu.",
                    HttpStatus.BAD_REQUEST, "SPEEDING_DETECTED");
        }

        // Fail closed when completion code is not configured; cap length and compare in constant time
        String expectedCode = survey.getSecretCompletionCode();
        if (expectedCode == null || expectedCode.isBlank()) {
            throw new BusinessException(
                    "Khảo sát chưa được cấu hình mã xác nhận hoàn thành.",
                    HttpStatus.CONFLICT,
                    "COMPLETION_CODE_NOT_CONFIGURED"
            );
        }
        String normalizedCode = completionCode == null ? "" : completionCode.trim();
        if (normalizedCode.isEmpty()
                || normalizedCode.length() > SurveyValidationRules.SECRET_CODE_MAX
                || !constantTimeEqualsIgnoreCase(expectedCode.trim(), normalizedCode)) {
            throw new BusinessException("Mã xác nhận hoàn thành không chính xác. Vui lòng kiểm tra mã ở trang cuối của form khảo sát.",
                    HttpStatus.BAD_REQUEST, "INVALID_COMPLETION_CODE");
        }

        // Fail closed when survey has no backing hold record from S3-04 approval
        Long approvalHoldId = survey.getApprovalHoldId();
        if (approvalHoldId == null) {
            throw new BusinessException(
                    "Khảo sát chưa có khoản tạm giữ ngân sách hợp lệ để chi trả thưởng.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_CONFIGURED"
            );
        }

        // Enforce 1 student = 1 submission atomically via uk_survey_student (no plaintext secret stored)
        List<Long> insertedSubmissionIds = jdbcTemplate.query(
                """
                INSERT INTO submissions (survey_id, student_id, completion_code, duration_seconds, status, submitted_at, reviewed_at)
                VALUES (?, ?, '[VERIFIED]', ?, 'APPROVED', ?, ?)
                ON CONFLICT (survey_id, student_id) DO NOTHING
                RETURNING id
                """,
                (rs, rowNum) -> rs.getLong(1),
                surveyId,
                studentId,
                durationSeconds,
                Timestamp.from(opNow),
                Timestamp.from(opNow)
        );
        if (insertedSubmissionIds.isEmpty()) {
            throw new BusinessException(
                    "Bạn đã nộp phản hồi cho khảo sát này trước đó.",
                    HttpStatus.CONFLICT,
                    "ALREADY_SUBMITTED"
            );
        }

        // Cộng số mẫu đã thu thập
        survey.setCurrentResponses(survey.getCurrentResponses() + 1);
        survey.setUpdatedAt(opNow);
        if (survey.getCurrentResponses() >= survey.getTargetResponses()) {
            survey.setStatus("COMPLETED");
        }
        surveyRepository.save(survey);

        // If caller holds a live ATT_STARTED reservation, consume it and settle from attempt_reserved (S4-01 B-01).
        List<Map<String, Object>> activeAttemptRows = jdbcTemplate.queryForList(
                """
                SELECT id, attempt_ref, start_journal_id, reserved_price_vnd, reserved_reward_vnd, reserved_fee_vnd
                FROM attempts
                WHERE survey_id = ? AND student_id = ? AND state = ?
                FOR UPDATE
                """,
                surveyId,
                studentId,
                ParticipationPolicy.STATE_STARTED
        );

        if (!activeAttemptRows.isEmpty()) {
            Map<String, Object> attemptRow = activeAttemptRows.get(0);
            long attemptId = ((Number) attemptRow.get("id")).longValue();
            String attemptRef = (String) attemptRow.get("attempt_ref");
            Long startJournalId = attemptRow.get("start_journal_id") == null
                    ? null
                    : ((Number) attemptRow.get("start_journal_id")).longValue();
            long reservedPrice = ((Number) attemptRow.get("reserved_price_vnd")).longValue();
            long reservedReward = ((Number) attemptRow.get("reserved_reward_vnd")).longValue();
            long reservedFee = ((Number) attemptRow.get("reserved_fee_vnd")).longValue();

            int attUpdated = jdbcTemplate.update(
                    """
                    UPDATE attempts
                    SET state = ?,
                        ended_at = ?,
                        end_reason = 'SUBMITTED',
                        updated_at = ?
                    WHERE id = ? AND state = ?
                    """,
                    ParticipationPolicy.STATE_SUBMITTED,
                    Timestamp.from(opNow),
                    Timestamp.from(opNow),
                    attemptId,
                    ParticipationPolicy.STATE_STARTED
            );
            if (attUpdated != 1) {
                throw new IllegalStateException("Expected attempt #" + attemptId + " to transition to ATT_SUBMITTED");
            }

            if (startJournalId != null) {
                Integer remainingActiveObj = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM attempts WHERE survey_id = ? AND state = ? AND expires_at > ?",
                        Integer.class,
                        surveyId,
                        ParticipationPolicy.STATE_STARTED,
                        Timestamp.from(opNow)
                );
                boolean hasMoreInFlight = (remainingActiveObj != null && remainingActiveObj > 0) || inFlightSubmissions > 0;
                walletService.settleSurveyAttemptFromReserved(
                        survey.getCreatorId(),
                        studentId,
                        survey.getId(),
                        approvalHoldId,
                        reservedPrice,
                        reservedReward,
                        reservedFee,
                        attemptRef,
                        survey.getTitle(),
                        hasMoreInFlight
                );
                return;
            }
        }

        // Legacy direct /submit fallback (no active ATT_STARTED reservation):
        // DEBIT survey_free(creator) P = CREDIT student_available R + CREDIT platform_revenue F
        long pricePerResponse = survey.getPricePerResponse();
        long rewardPerResponse = survey.getRewardPerResponse();
        long platformFee = survey.getPlatformFeePerResponse() != null
                ? survey.getPlatformFeePerResponse()
                : Math.subtractExact(pricePerResponse, rewardPerResponse);

        walletService.settleSurveySubmissionFromHold(
                survey.getCreatorId(),
                studentId,
                survey.getId(),
                approvalHoldId,
                pricePerResponse,
                rewardPerResponse,
                platformFee,
                survey.getTitle(),
                otherInFlightSlots > 0
        );
    }

    private static boolean constantTimeEqualsIgnoreCase(String expected, String actual) {
        byte[] expectedBytes = expected.toUpperCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        byte[] actualBytes = actual.toUpperCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedBytes, actualBytes);
    }

    private void requireSurveyOwner(Survey survey, Long actorUserId) {
        if (survey.getCreatorId() == null || !survey.getCreatorId().equals(actorUserId)) {
            throw new BusinessException(
                    "Chỉ chủ sở hữu khảo sát mới có quyền thao tác này.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }
    }

    private Long verifyOptionalOwnedGroup(Long ownerUserId, Long researchGroupId) {
        if (researchGroupId == null) {
            return null;
        }
        ResearchGroup group = researchGroupRepository.findById(researchGroupId)
                .orElseThrow(() -> new BusinessException(
                        "Không tìm thấy nhóm nghiên cứu đã chọn.",
                        HttpStatus.NOT_FOUND,
                        "GROUP_NOT_FOUND"
                ));
        if (group.getOwnerUserId() == null || !group.getOwnerUserId().equals(ownerUserId)) {
            throw new BusinessException(
                    "Bạn không có quyền gắn khảo sát vào nhóm nghiên cứu của người khác.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }
        return group.getId();
    }

    private static void applyQuoteSnapshot(Survey survey, PricingQuote quote, Instant snapshotAt) {
        survey.setPricePerResponse(quote.pricePerResponse());
        survey.setRewardPerResponse(quote.rewardPerResponse());
        survey.setPlatformFeePerResponse(quote.platformFeePerResponse());
        survey.setTotalBudget(quote.totalBudget());
        survey.setPricingConfigId(quote.pricingConfigId());
        survey.setPricingConfigVersion(quote.pricingConfigVersion());
        survey.setPricingTier(quote.tier().name());
        survey.setRewardRateBpsSnapshot(quote.rewardRateBps());
        survey.setPricingSnapshotAt(snapshotAt);
    }

    private void acquireSharedPricingReadLock() {
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock_shared(hashtextextended(?, 0))",
                rs -> {
                    rs.next();
                    return null;
                },
                PRICING_WRITE_LOCK_KEY
        );
    }

    private Instant getDbNow() {
        Timestamp ts = jdbcTemplate.queryForObject("SELECT clock_timestamp()", Timestamp.class);
        return ts == null ? Instant.now() : ts.toInstant();
    }

    private String toJson(Map<String, Object> metadata) {
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize survey audit metadata", ex);
        }
    }
}
