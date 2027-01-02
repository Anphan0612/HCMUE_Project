package vn.edu.hcmue.nckh.survey;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import vn.edu.hcmue.nckh.admin.AuditLogService;
import vn.edu.hcmue.nckh.admin.dto.PagedResponse;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.common.exception.GlobalExceptionHandler;
import vn.edu.hcmue.nckh.pricing.PricingEngine;
import vn.edu.hcmue.nckh.survey.dto.ApproveSubmissionRequest;
import vn.edu.hcmue.nckh.survey.dto.RejectSubmissionRequest;
import vn.edu.hcmue.nckh.survey.dto.StudentSubmissionHistoryItem;
import vn.edu.hcmue.nckh.survey.dto.StudentSubmissionHistoryResponse;
import vn.edu.hcmue.nckh.survey.dto.SurveySubmissionReviewItem;
import vn.edu.hcmue.nckh.survey.dto.SurveySubmissionsPageResponse;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.wallet.WalletService;
import vn.edu.hcmue.nckh.wallet.dto.WalletPendingBreakdown;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * S4-03 submission review, reasoned rejection, independent admin MANUAL_REVIEW queue,
 * and student history service.
 *
 * Canonical lock order: surveys (FOR UPDATE) -> submissions (FOR UPDATE) -> wallets (id ASC) -> wallet_holds (FOR UPDATE).
 * Never exposes secretCompletionCode or raw completion_code.
 */
@Service
public class SubmissionReviewService {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_MANUAL_REVIEW = "MANUAL_REVIEW";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_AUTO_APPROVED = "AUTO_APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_DISPUTED = "DISPUTED";
    public static final String STATUS_REJECTED_FINAL = "REJECTED_FINAL";

    public static final Set<String> VALID_REASON_CODES = Set.of(
            "MISSING_EXTERNAL_RESPONSE",
            "FAILED_ATTENTION_CHECK",
            "DUPLICATE_OR_LOW_EFFORT",
            "SUSPECTED_FRAUD",
            "OTHER"
    );
    private static final Set<String> VALID_STATUS_FILTERS = Set.of(
            "ALL",
            STATUS_PENDING,
            STATUS_MANUAL_REVIEW,
            STATUS_APPROVED,
            STATUS_AUTO_APPROVED,
            STATUS_REJECTED,
            STATUS_DISPUTED,
            STATUS_REJECTED_FINAL
    );
    private static final Set<String> DECIDED_STATUSES = Set.of(
            STATUS_APPROVED,
            STATUS_AUTO_APPROVED,
            STATUS_REJECTED,
            STATUS_DISPUTED,
            STATUS_REJECTED_FINAL
    );

    private static final int MIN_REJECTION_REASON_LENGTH = 10;
    private static final int MAX_REJECTION_REASON_LENGTH = 500;
    private static final int MAX_REVIEW_NOTE_LENGTH = 500;
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGE = 100_000;
    private static final int MAX_SEARCH_LENGTH = 200;
    private static final int APPEAL_WINDOW_BUSINESS_DAYS = 3;
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String HMAC_DOMAIN_PREFIX = "SUBMISSION-REVIEW-V1|";
    private static final Pattern CONTROL_CHAR_PATTERN = Pattern.compile("[\\p{Cntrl}]");

    private final SurveyRepository surveyRepository;
    private final WalletService walletService;
    private final AuditLogService auditLogService;
    private final ParticipationPolicy policy;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final String hmacSecret;
    private final String releaseMode;

    public SubmissionReviewService(
            SurveyRepository surveyRepository,
            WalletService walletService,
            AuditLogService auditLogService,
            ParticipationPolicy policy,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            @Value("${app.auth.session-hmac-secret}") String hmacSecret,
            @Value("${app.wallet.release-mode:SIMULATED}") String releaseMode
    ) {
        this.surveyRepository = surveyRepository;
        this.walletService = walletService;
        this.auditLogService = auditLogService;
        this.policy = policy;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        if (hmacSecret == null || hmacSecret.isBlank()) {
            throw new IllegalStateException("app.auth.session-hmac-secret must not be blank");
        }
        this.hmacSecret = hmacSecret;
        this.releaseMode = (releaseMode == null || releaseMode.isBlank())
                ? PricingEngine.RELEASE_MODE_SIMULATED
                : releaseMode.trim().toUpperCase(Locale.ROOT);
    }

    @Transactional(readOnly = true)
    public SurveySubmissionsPageResponse listSurveySubmissionsForCreatorOrAdmin(
            long surveyId,
            User principal,
            boolean isVerifiedAdmin,
            String statusFilter,
            String search,
            int page,
            int size
    ) {
        PrincipalAssertions.requireAuthenticated(principal);
        Survey survey = surveyRepository.findById(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát.", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));
        if (!survey.getCreatorId().equals(principal.getId()) && !isVerifiedAdmin) {
            throw new BusinessException(
                    "Bạn không có quyền xem danh sách phản hồi của khảo sát này.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }

        int safePage = clampPage(page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        String normalizedStatus = normalizeStatusFilter(statusFilter, "ALL");

        Map<String, Long> counts = loadSurveySubmissionCounts(surveyId);
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE sub.survey_id = ?");
        args.add(surveyId);
        appendStatusAndSearchFilters(where, args, normalizedStatus, search);

        PagedResponse<SurveySubmissionReviewItem> paged = queryReviewItemsPage(where.toString(), args, safePage, safeSize);
        return new SurveySubmissionsPageResponse(
                survey.getId(),
                survey.getTitle(),
                survey.getStatus(),
                survey.getTargetResponses() == null ? 0 : survey.getTargetResponses(),
                survey.getCurrentResponses() == null ? 0 : survey.getCurrentResponses(),
                counts.getOrDefault(STATUS_PENDING, 0L),
                counts.getOrDefault(STATUS_MANUAL_REVIEW, 0L),
                counts.getOrDefault(STATUS_APPROVED, 0L) + counts.getOrDefault(STATUS_AUTO_APPROVED, 0L),
                counts.getOrDefault(STATUS_REJECTED, 0L) + counts.getOrDefault(STATUS_DISPUTED, 0L) + counts.getOrDefault(STATUS_REJECTED_FINAL, 0L),
                paged
        );
    }

    @Transactional(readOnly = true)
    public PagedResponse<SurveySubmissionReviewItem> listManualReviewSubmissionsForAdmin(
            User admin,
            Long surveyId,
            String statusFilter,
            String search,
            int page,
            int size
    ) {
        PrincipalAssertions.requireAdmin(admin);
        int safePage = clampPage(page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        String normalizedStatus = normalizeStatusFilter(statusFilter, STATUS_MANUAL_REVIEW);

        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (surveyId != null) {
            where.append(" AND sub.survey_id = ?");
            args.add(surveyId);
        }
        appendStatusAndSearchFilters(where, args, normalizedStatus, search);

        return queryReviewItemsPage(where.toString(), args, safePage, safeSize);
    }

    @Transactional
    public SurveySubmissionReviewItem approveByCreator(
            long surveyId,
            long submissionId,
            long creatorId,
            ApproveSubmissionRequest request,
            String clientIp
    ) {
        rejectUnknownFields(request == null ? List.of() : request.unknownFields());
        String reviewNote = normalizeOptionalNote(request == null ? null : request.reviewNote());
        String idempotencyKey = normalizeOptionalIdempotencyKey(request == null ? null : request.idempotencyKey());
        String fingerprint = computeHmacHex(
                HMAC_DOMAIN_PREFIX + "APPROVE|CREATOR|" + creatorId + "|" + surveyId + "|" + submissionId + "|" + (reviewNote == null ? "" : reviewNote)
        );

        // Canonical lock order: surveys -> submissions -> wallets (id ASC) -> wallet_holds
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát.", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));
        if (!survey.getCreatorId().equals(creatorId)) {
            throw new BusinessException(
                    "Chỉ chủ sở hữu khảo sát mới có quyền duyệt phản hồi này.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }

        LockedSubmission sub = lockSubmission(surveyId, submissionId);
        SurveySubmissionReviewItem replay = checkIdempotencyOrAlreadyReviewed(sub, creatorId, idempotencyKey, fingerprint, STATUS_PENDING, false);
        if (replay != null) {
            return replay;
        }
        if (STATUS_MANUAL_REVIEW.equals(sub.status())) {
            throw new BusinessException(
                    "Phản hồi này đang được gắn cờ kiểm duyệt thủ công và chỉ quản trị viên độc lập mới có quyền xử lý.",
                    HttpStatus.FORBIDDEN,
                    "MANUAL_REVIEW_ADMIN_ONLY"
            );
        }
        if (!STATUS_PENDING.equals(sub.status())) {
            throw new BusinessException(
                    "Phản hồi này đã được xử lý trước đó.",
                    HttpStatus.CONFLICT,
                    "SUBMISSION_ALREADY_REVIEWED"
            );
        }

        return executeApprove(survey, sub, creatorId, "CREATOR", reviewNote, idempotencyKey, fingerprint, "SUBMISSION_APPROVED", clientIp);
    }

    @Transactional
    public SurveySubmissionReviewItem rejectByCreator(
            long surveyId,
            long submissionId,
            long creatorId,
            RejectSubmissionRequest request,
            String clientIp
    ) {
        rejectUnknownFields(request == null ? List.of() : request.unknownFields());
        String reasonCode = normalizeAndValidateReasonCode(request == null ? null : request.reasonCode());
        String reason = normalizeAndValidateRejectionReason(request == null ? null : request.reason());
        String idempotencyKey = normalizeOptionalIdempotencyKey(request == null ? null : request.idempotencyKey());
        String fingerprint = computeHmacHex(
                HMAC_DOMAIN_PREFIX + "REJECT|CREATOR|" + creatorId + "|" + surveyId + "|" + submissionId + "|" + reasonCode + "|" + reason
        );

        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát.", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));
        if (!survey.getCreatorId().equals(creatorId)) {
            throw new BusinessException(
                    "Chỉ chủ sở hữu khảo sát mới có quyền từ chối phản hồi này.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }

        LockedSubmission sub = lockSubmission(surveyId, submissionId);
        SurveySubmissionReviewItem replay = checkIdempotencyOrAlreadyReviewed(sub, creatorId, idempotencyKey, fingerprint, STATUS_PENDING, false);
        if (replay != null) {
            return replay;
        }
        if (STATUS_MANUAL_REVIEW.equals(sub.status())) {
            throw new BusinessException(
                    "Phản hồi này đang được gắn cờ kiểm duyệt thủ công và chỉ quản trị viên độc lập mới có quyền xử lý.",
                    HttpStatus.FORBIDDEN,
                    "MANUAL_REVIEW_ADMIN_ONLY"
            );
        }
        if (!STATUS_PENDING.equals(sub.status())) {
            throw new BusinessException(
                    "Phản hồi này đã được xử lý trước đó.",
                    HttpStatus.CONFLICT,
                    "SUBMISSION_ALREADY_REVIEWED"
            );
        }

        return executeReject(survey, sub, creatorId, "CREATOR", reasonCode, reason, idempotencyKey, fingerprint, "SUBMISSION_REJECTED", clientIp);
    }

    @Transactional
    public SurveySubmissionReviewItem approveByAdmin(
            long submissionId,
            User admin,
            ApproveSubmissionRequest request,
            String clientIp
    ) {
        PrincipalAssertions.requireAdmin(admin);
        rejectUnknownFields(request == null ? List.of() : request.unknownFields());
        String reviewNote = normalizeOptionalNote(request == null ? null : request.reviewNote());
        String idempotencyKey = normalizeOptionalIdempotencyKey(request == null ? null : request.idempotencyKey());

        Long surveyId = lookupSurveyIdBySubmissionId(submissionId);
        String fingerprint = computeHmacHex(
                HMAC_DOMAIN_PREFIX + "APPROVE|ADMIN|" + admin.getId() + "|" + surveyId + "|" + submissionId + "|" + (reviewNote == null ? "" : reviewNote)
        );

        // Lock survey FIRST, then submission to preserve canonical lock order
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát.", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));
        LockedSubmission sub = lockSubmission(surveyId, submissionId);
        assertAdminIndependence(admin.getId(), survey, sub.studentId());

        SurveySubmissionReviewItem replay = checkIdempotencyOrAlreadyReviewed(sub, admin.getId(), idempotencyKey, fingerprint, STATUS_MANUAL_REVIEW, true);
        if (replay != null) {
            return replay;
        }
        if (DECIDED_STATUSES.contains(sub.status())) {
            throw new BusinessException("Phản hồi này đã được xử lý trước đó.", HttpStatus.CONFLICT, "SUBMISSION_ALREADY_REVIEWED");
        }
        if (!STATUS_MANUAL_REVIEW.equals(sub.status())) {
            throw new BusinessException(
                    "Chỉ những phản hồi ở trạng thái kiểm duyệt thủ công (MANUAL_REVIEW) mới được xử lý qua hàng chờ quản trị.",
                    HttpStatus.CONFLICT,
                    "SUBMISSION_NOT_IN_MANUAL_REVIEW"
            );
        }

        return executeApprove(survey, sub, admin.getId(), "ADMIN", reviewNote, idempotencyKey, fingerprint, "SUBMISSION_MANUAL_APPROVED", clientIp);
    }

    @Transactional
    public SurveySubmissionReviewItem rejectByAdmin(
            long submissionId,
            User admin,
            RejectSubmissionRequest request,
            String clientIp
    ) {
        PrincipalAssertions.requireAdmin(admin);
        rejectUnknownFields(request == null ? List.of() : request.unknownFields());
        String reasonCode = normalizeAndValidateReasonCode(request == null ? null : request.reasonCode());
        String reason = normalizeAndValidateRejectionReason(request == null ? null : request.reason());
        String idempotencyKey = normalizeOptionalIdempotencyKey(request == null ? null : request.idempotencyKey());

        Long surveyId = lookupSurveyIdBySubmissionId(submissionId);
        String fingerprint = computeHmacHex(
                HMAC_DOMAIN_PREFIX + "REJECT|ADMIN|" + admin.getId() + "|" + surveyId + "|" + submissionId + "|" + reasonCode + "|" + reason
        );

        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát.", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));
        LockedSubmission sub = lockSubmission(surveyId, submissionId);
        assertAdminIndependence(admin.getId(), survey, sub.studentId());

        SurveySubmissionReviewItem replay = checkIdempotencyOrAlreadyReviewed(sub, admin.getId(), idempotencyKey, fingerprint, STATUS_MANUAL_REVIEW, true);
        if (replay != null) {
            return replay;
        }
        if (DECIDED_STATUSES.contains(sub.status())) {
            throw new BusinessException("Phản hồi này đã được xử lý trước đó.", HttpStatus.CONFLICT, "SUBMISSION_ALREADY_REVIEWED");
        }
        if (!STATUS_MANUAL_REVIEW.equals(sub.status())) {
            throw new BusinessException(
                    "Chỉ những phản hồi ở trạng thái kiểm duyệt thủ công (MANUAL_REVIEW) mới được xử lý qua hàng chờ quản trị.",
                    HttpStatus.CONFLICT,
                    "SUBMISSION_NOT_IN_MANUAL_REVIEW"
            );
        }

        return executeReject(survey, sub, admin.getId(), "ADMIN", reasonCode, reason, idempotencyKey, fingerprint, "SUBMISSION_MANUAL_REJECTED", clientIp);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StudentSubmissionHistoryResponse listMySubmissions(
            long studentId,
            String statusFilter,
            int page,
            int size
    ) {
        int safePage = clampPage(page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        String normalizedStatus = normalizeStatusFilter(statusFilter, "ALL");
        // Pure read-only wallet lookup (never INSERT into wallets inside @Transactional(readOnly = true))
        long[] walletBalances = jdbcTemplate.query(
                "SELECT available_balance, pending_balance, total_earned FROM wallets WHERE user_id = ? AND book_code = ?",
                rs -> rs.next()
                        ? new long[] { rs.getLong(1), rs.getLong(2), rs.getLong(3) }
                        : new long[] { 0L, 0L, 0L },
                studentId,
                PricingEngine.RELEASE_MODE_SIMULATED
        );
        if (walletBalances == null) {
            walletBalances = new long[] { 0L, 0L, 0L };
        }
        WalletPendingBreakdown pendingBreakdown = walletService.computeWalletPendingBreakdown(studentId);

        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE sub.student_id = ?");
        args.add(studentId);
        if (!"ALL".equals(normalizedStatus)) {
            where.append(" AND sub.status = ?");
            args.add(normalizedStatus);
        }

        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM submissions sub" + where,
                Long.class,
                args.toArray()
        );
        long totalElements = total == null ? 0L : total;
        int totalPages = totalElements == 0L ? 0 : (int) Math.ceil((double) totalElements / safeSize);

        List<Object> queryArgs = new ArrayList<>(args);
        queryArgs.add(safeSize);
        queryArgs.add((long) safePage * safeSize);

        List<StudentSubmissionHistoryItem> items = jdbcTemplate.query(
                "SELECT sub.id, sub.survey_id, s.title AS survey_title, sub.attempt_ref,"
                        + " sub.status, sub.too_fast_flag, sub.duration_seconds, a.min_duration_seconds,"
                        + " sub.reserved_reward_vnd, sub.submitted_at, sub.auto_approve_due_at,"
                        + " sub.reviewed_at, sub.reviewer_role, sub.rejection_reason_code, sub.rejection_reason,"
                        + " sub.rejection_notice_at, sub.appeal_deadline_at"
                        + " FROM submissions sub"
                        + " JOIN surveys s ON s.id = sub.survey_id"
                        + " LEFT JOIN attempts a ON a.id = sub.attempt_id"
                        + where
                        + " ORDER BY sub.submitted_at DESC, sub.id DESC LIMIT ? OFFSET ?",
                (rs, rowNum) -> new StudentSubmissionHistoryItem(
                        rs.getLong("id"),
                        rs.getLong("survey_id"),
                        rs.getString("survey_title"),
                        rs.getString("attempt_ref"),
                        rs.getString("status"),
                        rs.getBoolean("too_fast_flag"),
                        rs.getInt("duration_seconds"),
                        getNullableInt(rs, "min_duration_seconds"),
                        getNullableLong(rs, "reserved_reward_vnd"),
                        ParticipationPolicy.getInstant(rs, "submitted_at"),
                        ParticipationPolicy.getInstant(rs, "auto_approve_due_at"),
                        ParticipationPolicy.getInstant(rs, "reviewed_at"),
                        rs.getString("reviewer_role"),
                        rs.getString("rejection_reason_code"),
                        rs.getString("rejection_reason"),
                        ParticipationPolicy.getInstant(rs, "rejection_notice_at"),
                        ParticipationPolicy.getInstant(rs, "appeal_deadline_at"),
                        releaseMode
                ),
                queryArgs.toArray()
        );

        return new StudentSubmissionHistoryResponse(
                walletBalances[0],
                walletBalances[1],
                walletBalances[2],
                pendingBreakdown.studentPendingRewardVnd(),
                pendingBreakdown.studentWithdrawingVnd(),
                pendingBreakdown.creatorSurveyEscrowVnd(),
                releaseMode,
                new PagedResponse<>(items, safePage, safeSize, totalElements, totalPages)
        );
    }

    private SurveySubmissionReviewItem executeApprove(
            Survey survey,
            LockedSubmission sub,
            long actorUserId,
            String reviewerRole,
            String reviewNote,
            String idempotencyKey,
            String fingerprint,
            String auditAction,
            String clientIp
    ) {
        if (survey.getApprovalHoldId() == null || sub.reservedPriceVnd() == null
                || sub.reservedRewardVnd() == null || sub.reservedFeeVnd() == null) {
            throw new BusinessException(
                    "Phản hồi này không có ảnh chụp tạm giữ ngân sách hợp lệ để duyệt theo luồng sổ cái mới.",
                    HttpStatus.CONFLICT,
                    "SUBMISSION_MISSING_ESCROW_SNAPSHOT"
            );
        }
        assertIdempotencyKeyNotUsedOnAnotherSubmission(actorUserId, idempotencyKey, sub.id());

        Instant serverNow = policy.getDbNowMicros();
        int updatedRows;
        try {
            updatedRows = jdbcTemplate.update(
                    "UPDATE submissions"
                            + " SET status = ?, reviewed_at = ?, reviewed_by = ?, reviewer_role = ?,"
                            + " review_note = ?, review_idempotency_key = ?, review_request_fingerprint = ?,"
                            + " auto_approve_due_at = NULL"
                            + " WHERE id = ? AND survey_id = ? AND status = ?",
                    STATUS_APPROVED,
                    Timestamp.from(serverNow),
                    actorUserId,
                    reviewerRole,
                    reviewNote,
                    idempotencyKey,
                    fingerprint,
                    sub.id(),
                    survey.getId(),
                    sub.status()
            );
        } catch (DataIntegrityViolationException ex) {
            throw translateReviewConstraintViolation(ex);
        }
        if (updatedRows != 1) {
            throw new BusinessException("Phản hồi này đã được xử lý trước đó.", HttpStatus.CONFLICT, "SUBMISSION_ALREADY_REVIEWED");
        }

        jdbcTemplate.update(
                "UPDATE surveys SET current_responses = current_responses + 1, updated_at = ? WHERE id = ?",
                Timestamp.from(serverNow),
                survey.getId()
        );

        boolean hasMoreInFlight = hasAnyInFlightObligation(survey.getId());
        long journalId;
        try {
            journalId = walletService.approvePendingSubmission(
                    survey.getCreatorId(),
                    sub.studentId(),
                    survey.getId(),
                    survey.getApprovalHoldId(),
                    sub.reservedPriceVnd(),
                    sub.reservedRewardVnd(),
                    sub.reservedFeeVnd(),
                    actorUserId,
                    sub.attemptRef() == null ? ("SUB-" + sub.id()) : sub.attemptRef(),
                    survey.getTitle(),
                    hasMoreInFlight,
                    sub.id()
            );
        } catch (DataIntegrityViolationException ex) {
            throw translateReviewConstraintViolation(ex);
        }

        jdbcTemplate.update(
                "UPDATE submissions SET decision_journal_id = ? WHERE id = ?",
                journalId,
                sub.id()
        );

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("submissionId", sub.id());
        meta.put("surveyId", survey.getId());
        meta.put("attemptRef", sub.attemptRef());
        meta.put("reviewerRole", reviewerRole);
        meta.put("journalId", journalId);
        meta.put("rewardVnd", sub.reservedRewardVnd());
        meta.put("feeVnd", sub.reservedFeeVnd());
        auditLogService.record(
                auditAction,
                actorUserId,
                sub.studentId(),
                reviewNote != null ? reviewNote : "Duyệt phản hồi khảo sát",
                clientIp,
                toJson(meta)
        );

        return loadReviewItemById(sub.id());
    }

    private SurveySubmissionReviewItem executeReject(
            Survey survey,
            LockedSubmission sub,
            long actorUserId,
            String reviewerRole,
            String reasonCode,
            String reason,
            String idempotencyKey,
            String fingerprint,
            String auditAction,
            String clientIp
    ) {
        if (survey.getApprovalHoldId() == null || sub.reservedPriceVnd() == null
                || sub.reservedRewardVnd() == null || sub.reservedFeeVnd() == null) {
            throw new BusinessException(
                    "Phản hồi này không có ảnh chụp tạm giữ ngân sách hợp lệ để từ chối theo luồng sổ cái mới.",
                    HttpStatus.CONFLICT,
                    "SUBMISSION_MISSING_ESCROW_SNAPSHOT"
            );
        }
        assertIdempotencyKeyNotUsedOnAnotherSubmission(actorUserId, idempotencyKey, sub.id());

        Instant noticeAt = policy.getDbNowMicros();
        Instant appealDeadline = computeAppealDeadlineVn(noticeAt, APPEAL_WINDOW_BUSINESS_DAYS);

        int updatedRows;
        try {
            updatedRows = jdbcTemplate.update(
                    "UPDATE submissions"
                            + " SET status = ?, reviewed_at = ?, reviewed_by = ?, reviewer_role = ?,"
                            + " rejection_reason_code = ?, rejection_reason = ?,"
                            + " review_idempotency_key = ?, review_request_fingerprint = ?,"
                            + " rejection_notice_at = ?, appeal_deadline_at = ?, auto_approve_due_at = NULL"
                            + " WHERE id = ? AND survey_id = ? AND status = ?",
                    STATUS_REJECTED,
                    Timestamp.from(noticeAt),
                    actorUserId,
                    reviewerRole,
                    reasonCode,
                    reason,
                    idempotencyKey,
                    fingerprint,
                    Timestamp.from(noticeAt),
                    Timestamp.from(appealDeadline),
                    sub.id(),
                    survey.getId(),
                    sub.status()
            );
        } catch (DataIntegrityViolationException ex) {
            throw translateReviewConstraintViolation(ex);
        }
        if (updatedRows != 1) {
            throw new BusinessException("Phản hồi này đã được xử lý trước đó.", HttpStatus.CONFLICT, "SUBMISSION_ALREADY_REVIEWED");
        }

        long journalId;
        try {
            journalId = walletService.rejectPendingSubmission(
                    survey.getCreatorId(),
                    sub.studentId(),
                    survey.getId(),
                    survey.getApprovalHoldId(),
                    sub.reservedPriceVnd(),
                    sub.reservedRewardVnd(),
                    sub.reservedFeeVnd(),
                    actorUserId,
                    sub.attemptRef() == null ? ("SUB-" + sub.id()) : sub.attemptRef(),
                    survey.getTitle(),
                    sub.id()
            );
        } catch (DataIntegrityViolationException ex) {
            throw translateReviewConstraintViolation(ex);
        }

        jdbcTemplate.update(
                "UPDATE submissions SET decision_journal_id = ? WHERE id = ?",
                journalId,
                sub.id()
        );

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("submissionId", sub.id());
        meta.put("surveyId", survey.getId());
        meta.put("attemptRef", sub.attemptRef());
        meta.put("reviewerRole", reviewerRole);
        meta.put("reasonCode", reasonCode);
        meta.put("journalId", journalId);
        meta.put("rejectionReserveVnd", sub.reservedPriceVnd());
        meta.put("appealDeadlineAt", appealDeadline.toString());
        auditLogService.record(
                auditAction,
                actorUserId,
                sub.studentId(),
                reason,
                clientIp,
                toJson(meta)
        );

        return loadReviewItemById(sub.id());
    }

    private SurveySubmissionReviewItem checkIdempotencyOrAlreadyReviewed(
            LockedSubmission sub,
            long actorUserId,
            String idempotencyKey,
            String fingerprint,
            String expectedStatus,
            boolean isAdminQueue
    ) {
        if (idempotencyKey != null && sub.reviewIdempotencyKey() != null
                && idempotencyKey.equals(sub.reviewIdempotencyKey())) {
            boolean sameActor = sub.reviewedBy() != null && sub.reviewedBy() == actorUserId;
            boolean matches = sameActor && sub.reviewRequestFingerprint() != null
                    && MessageDigest.isEqual(
                            sub.reviewRequestFingerprint().getBytes(StandardCharsets.UTF_8),
                            fingerprint.getBytes(StandardCharsets.UTF_8)
                    );
            if (!matches) {
                throw new BusinessException(
                        "Mã chống lặp (idempotencyKey) đã được dùng cho một quyết định hoặc lý do khác trên phản hồi này.",
                        HttpStatus.CONFLICT,
                        "IDEMPOTENCY_CONFLICT"
                );
            }
            return loadReviewItemById(sub.id());
        }
        if (DECIDED_STATUSES.contains(sub.status())) {
            throw new BusinessException("Phản hồi này đã được xử lý trước đó.", HttpStatus.CONFLICT, "SUBMISSION_ALREADY_REVIEWED");
        }
        if (!isAdminQueue && !expectedStatus.equals(sub.status()) && STATUS_MANUAL_REVIEW.equals(sub.status())) {
            return null; // Caller throws MANUAL_REVIEW_ADMIN_ONLY with clear message
        }
        return null;
    }

    private static RuntimeException translateReviewConstraintViolation(DataIntegrityViolationException ex) {
        Throwable cause = ex.getMostSpecificCause();
        if (cause instanceof PSQLException psql && "23505".equals(psql.getSQLState())) {
            ServerErrorMessage serverMsg = psql.getServerErrorMessage();
            String constraint = serverMsg == null ? null : serverMsg.getConstraint();
            if ("uk_submissions_review_actor_idem".equals(constraint)) {
                return new BusinessException(
                        "Mã chống lặp (idempotencyKey) đã được dùng cho một phản hồi khác.",
                        HttpStatus.CONFLICT,
                        "IDEMPOTENCY_CONFLICT"
                );
            }
            if ("uk_ledger_journals_submission_final_decision".equals(constraint)) {
                return new BusinessException(
                        "Phản hồi này đã được quyết toán trước đó.",
                        HttpStatus.CONFLICT,
                        "SUBMISSION_ALREADY_REVIEWED"
                );
            }
        }
        return ex;
    }

    private void assertIdempotencyKeyNotUsedOnAnotherSubmission(long actorUserId, String idempotencyKey, long currentSubmissionId) {
        if (idempotencyKey == null) return;
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM submissions WHERE reviewed_by = ? AND review_idempotency_key = ? AND id <> ?",
                Integer.class,
                actorUserId,
                idempotencyKey,
                currentSubmissionId
        );
        if (count != null && count > 0) {
            throw new BusinessException(
                    "Mã chống lặp (idempotencyKey) đã được dùng cho một phản hồi khác.",
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_CONFLICT"
            );
        }
    }

    /**
     * Counts ALL ATT_STARTED attempts (including overdue unswept ones whose funds are still in attempt_reserved)
     * plus all non-finalized submissions so wallet_holds.status never flips to SETTLED prematurely.
     */
    private boolean hasAnyInFlightObligation(long surveyId) {
        Integer activeAttempts = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attempts WHERE survey_id = ? AND state = 'ATT_STARTED'",
                Integer.class,
                surveyId
        );
        Integer inFlightSubmissions = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM submissions WHERE survey_id = ? AND status IN ('PENDING', 'MANUAL_REVIEW', 'REJECTED', 'DISPUTED')",
                Integer.class,
                surveyId
        );
        return (activeAttempts != null && activeAttempts > 0)
                || (inFlightSubmissions != null && inFlightSubmissions > 0);
    }

    private void assertAdminIndependence(long adminId, Survey survey, long studentId) {
        if (adminId == survey.getCreatorId() || adminId == studentId) {
            throw new BusinessException(
                    "Quản trị viên có xung đột lợi ích không được tự kiểm duyệt phản hồi này.",
                    HttpStatus.FORBIDDEN,
                    "ADMIN_CONFLICT_OF_INTEREST"
            );
        }
        if (survey.getResearchGroupId() != null) {
            Long ownerId = jdbcTemplate.query(
                    "SELECT owner_user_id FROM research_groups WHERE id = ?",
                    rs -> rs.next() ? rs.getLong(1) : null,
                    survey.getResearchGroupId()
            );
            if (ownerId != null && ownerId == adminId) {
                throw new BusinessException(
                        "Quản trị viên là chủ nhóm nghiên cứu của khảo sát nên không được tự kiểm duyệt phản hồi này.",
                        HttpStatus.FORBIDDEN,
                        "ADMIN_CONFLICT_OF_INTEREST"
                );
            }
        }
    }

    private Long lookupSurveyIdBySubmissionId(long submissionId) {
        Long surveyId = jdbcTemplate.query(
                "SELECT survey_id FROM submissions WHERE id = ?",
                rs -> rs.next() ? rs.getLong(1) : null,
                submissionId
        );
        if (surveyId == null) {
            throw new BusinessException("Không tìm thấy phản hồi khảo sát.", HttpStatus.NOT_FOUND, "SUBMISSION_NOT_FOUND");
        }
        return surveyId;
    }

    private LockedSubmission lockSubmission(long surveyId, long submissionId) {
        List<LockedSubmission> rows = jdbcTemplate.query(
                "SELECT id, survey_id, student_id, attempt_ref, status, reviewed_by, review_idempotency_key,"
                        + " review_request_fingerprint, reserved_price_vnd, reserved_reward_vnd, reserved_fee_vnd"
                        + " FROM submissions WHERE id = ? AND survey_id = ? FOR UPDATE",
                (rs, rowNum) -> new LockedSubmission(
                        rs.getLong("id"),
                        rs.getLong("survey_id"),
                        rs.getLong("student_id"),
                        rs.getString("attempt_ref"),
                        rs.getString("status"),
                        getNullableLong(rs, "reviewed_by"),
                        rs.getString("review_idempotency_key"),
                        rs.getString("review_request_fingerprint"),
                        getNullableLong(rs, "reserved_price_vnd"),
                        getNullableLong(rs, "reserved_reward_vnd"),
                        getNullableLong(rs, "reserved_fee_vnd")
                ),
                submissionId,
                surveyId
        );
        if (rows.isEmpty()) {
            throw new BusinessException("Không tìm thấy phản hồi khảo sát.", HttpStatus.NOT_FOUND, "SUBMISSION_NOT_FOUND");
        }
        return rows.get(0);
    }

    private Map<String, Long> loadSurveySubmissionCounts(long surveyId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT status, COUNT(*) AS cnt FROM submissions WHERE survey_id = ? GROUP BY status",
                rs -> {
                    counts.put(rs.getString("status"), rs.getLong("cnt"));
                },
                surveyId
        );
        return counts;
    }

    private PagedResponse<SurveySubmissionReviewItem> queryReviewItemsPage(
            String whereClause,
            List<Object> args,
            int page,
            int size
    ) {
        String fromJoin = " FROM submissions sub"
                + " JOIN surveys s ON s.id = sub.survey_id"
                + " JOIN users u ON u.id = sub.student_id"
                + " LEFT JOIN attempts a ON a.id = sub.attempt_id";

        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*)" + fromJoin + whereClause,
                Long.class,
                args.toArray()
        );
        long totalElements = total == null ? 0L : total;
        int totalPages = totalElements == 0L ? 0 : (int) Math.ceil((double) totalElements / size);

        List<Object> queryArgs = new ArrayList<>(args);
        queryArgs.add(size);
        queryArgs.add((long) page * size);

        List<SurveySubmissionReviewItem> items = jdbcTemplate.query(
                reviewItemSelectSql() + fromJoin + whereClause
                        + " ORDER BY CASE WHEN sub.status IN ('PENDING', 'MANUAL_REVIEW') THEN 0 ELSE 1 END,"
                        + " sub.submitted_at ASC, sub.id ASC LIMIT ? OFFSET ?",
                this::mapReviewItem,
                queryArgs.toArray()
        );
        return new PagedResponse<>(items, page, size, totalElements, totalPages);
    }

    private SurveySubmissionReviewItem loadReviewItemById(long submissionId) {
        List<SurveySubmissionReviewItem> rows = jdbcTemplate.query(
                reviewItemSelectSql()
                        + " FROM submissions sub"
                        + " JOIN surveys s ON s.id = sub.survey_id"
                        + " JOIN users u ON u.id = sub.student_id"
                        + " LEFT JOIN attempts a ON a.id = sub.attempt_id"
                        + " WHERE sub.id = ?",
                this::mapReviewItem,
                submissionId
        );
        if (rows.isEmpty()) {
            throw new BusinessException("Không tìm thấy phản hồi khảo sát.", HttpStatus.NOT_FOUND, "SUBMISSION_NOT_FOUND");
        }
        return rows.get(0);
    }

    private static String reviewItemSelectSql() {
        return "SELECT sub.id, sub.survey_id, s.title AS survey_title, sub.attempt_id, sub.attempt_ref,"
                + " sub.student_id, u.full_name AS student_name, u.email AS student_email, u.mssv AS student_mssv,"
                + " sub.duration_seconds, a.min_duration_seconds, sub.too_fast_flag, sub.status,"
                + " sub.submitted_at, sub.auto_approve_due_at, sub.reviewed_at, sub.reviewer_role,"
                + " sub.rejection_reason_code, sub.rejection_reason, sub.review_note,"
                + " sub.rejection_notice_at, sub.appeal_deadline_at,"
                + " sub.reserved_price_vnd, sub.reserved_reward_vnd, sub.reserved_fee_vnd, sub.decision_journal_id";
    }

    private SurveySubmissionReviewItem mapReviewItem(ResultSet rs, int rowNum) throws SQLException {
        return new SurveySubmissionReviewItem(
                rs.getLong("id"),
                rs.getLong("survey_id"),
                rs.getString("survey_title"),
                getNullableLong(rs, "attempt_id"),
                rs.getString("attempt_ref"),
                rs.getLong("student_id"),
                rs.getString("student_name"),
                maskEmail(rs.getString("student_email")),
                rs.getString("student_mssv"),
                rs.getInt("duration_seconds"),
                getNullableInt(rs, "min_duration_seconds"),
                rs.getBoolean("too_fast_flag"),
                rs.getString("status"),
                ParticipationPolicy.getInstant(rs, "submitted_at"),
                ParticipationPolicy.getInstant(rs, "auto_approve_due_at"),
                ParticipationPolicy.getInstant(rs, "reviewed_at"),
                rs.getString("reviewer_role"),
                rs.getString("rejection_reason_code"),
                rs.getString("rejection_reason"),
                rs.getString("review_note"),
                ParticipationPolicy.getInstant(rs, "rejection_notice_at"),
                ParticipationPolicy.getInstant(rs, "appeal_deadline_at"),
                getNullableLong(rs, "reserved_price_vnd"),
                getNullableLong(rs, "reserved_reward_vnd"),
                getNullableLong(rs, "reserved_fee_vnd"),
                getNullableLong(rs, "decision_journal_id"),
                releaseMode
        );
    }

    private static void appendStatusAndSearchFilters(
            StringBuilder where,
            List<Object> args,
            String normalizedStatus,
            String search
    ) {
        if (!"ALL".equals(normalizedStatus)) {
            where.append(" AND sub.status = ?");
            args.add(normalizedStatus);
        }
        String trimmedSearch = search == null ? "" : search.trim();
        if (trimmedSearch.length() > MAX_SEARCH_LENGTH) {
            throw new BusinessException("Từ khóa tìm kiếm không được vượt quá 200 ký tự.", HttpStatus.BAD_REQUEST, "INVALID_SEARCH");
        }
        if (!trimmedSearch.isEmpty()) {
            String escaped = trimmedSearch.toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_");
            String pattern = "%" + escaped + "%";
            where.append(" AND (LOWER(COALESCE(sub.attempt_ref, '')) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(u.full_name, '')) LIKE ? ESCAPE '\\'"
                    + " OR LOWER(COALESCE(u.mssv, '')) LIKE ? ESCAPE '\\')");
            args.add(pattern);
            args.add(pattern);
            args.add(pattern);
        }
    }

    private static int clampPage(int page) {
        return Math.min(Math.max(0, page), MAX_PAGE);
    }

    public static Instant computeAppealDeadlineVn(Instant noticeAt, int businessDays) {
        ZonedDateTime cursor = noticeAt.atZone(ParticipationPolicy.VN_ZONE);
        int added = 0;
        while (added < businessDays) {
            cursor = cursor.plusDays(1);
            DayOfWeek dow = cursor.getDayOfWeek();
            if (dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY) {
                added++;
            }
        }
        return cursor.toInstant().truncatedTo(ChronoUnit.MICROS);
    }

    static String maskEmail(String email) {
        if (email == null || email.isBlank()) return "";
        int at = email.indexOf('@');
        if (at <= 0) return "***";
        String local = email.substring(0, at);
        String domain = email.substring(at);
        String prefix = local.length() <= 2 ? local.substring(0, 1) : local.substring(0, 2);
        return prefix + "***" + domain;
    }

    private static String normalizeStatusFilter(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!VALID_STATUS_FILTERS.contains(normalized)) {
            throw new BusinessException("Bộ lọc trạng thái phản hồi không hợp lệ.", HttpStatus.BAD_REQUEST, "INVALID_STATUS_FILTER");
        }
        return normalized;
    }

    private static String normalizeAndValidateReasonCode(String raw) {
        String normalized = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!VALID_REASON_CODES.contains(normalized)) {
            throw new BusinessException(
                    "Mã lý do từ chối không hợp lệ.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REJECTION_REASON_CODE"
            );
        }
        return normalized;
    }

    private static String normalizeAndValidateRejectionReason(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        int codePoints = trimmed.codePointCount(0, trimmed.length());
        if (codePoints < MIN_REJECTION_REASON_LENGTH || codePoints > MAX_REJECTION_REASON_LENGTH) {
            throw new BusinessException(
                    "Lý do từ chối phải từ 10 đến 500 ký tự để sinh viên nắm rõ và có thể khiếu nại.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REJECTION_REASON"
            );
        }
        return trimmed;
    }

    private static String normalizeOptionalNote(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_REVIEW_NOTE_LENGTH) {
            throw new BusinessException("Ghi chú duyệt không được vượt quá 500 ký tự.", HttpStatus.BAD_REQUEST, "INVALID_REVIEW_NOTE");
        }
        return trimmed;
    }

    private static String normalizeOptionalIdempotencyKey(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH || CONTROL_CHAR_PATTERN.matcher(trimmed).find()) {
            throw new BusinessException("Mã chống lặp (idempotencyKey) không hợp lệ.", HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY");
        }
        return trimmed;
    }

    private static void rejectUnknownFields(List<String> unknownFields) {
        if (unknownFields != null && !unknownFields.isEmpty()) {
            String sanitized = GlobalExceptionHandler.sanitizeFieldName(unknownFields.get(0));
            String message = sanitized.isEmpty()
                    ? "Dữ liệu yêu cầu chứa trường không được hỗ trợ."
                    : "Trường '" + sanitized + "' không được hỗ trợ.";
            throw new BusinessException(message, HttpStatus.BAD_REQUEST, "UNSUPPORTED_FIELD");
        }
    }

    private String computeHmacHex(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(hmacSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("Unable to compute review idempotency HMAC", ex);
        }
    }

    private String toJson(Map<String, Object> data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize submission review audit metadata", ex);
        }
    }

    private static Long getNullableLong(ResultSet rs, String col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }

    private static Integer getNullableInt(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private record LockedSubmission(
            long id,
            long surveyId,
            long studentId,
            String attemptRef,
            String status,
            Long reviewedBy,
            String reviewIdempotencyKey,
            String reviewRequestFingerprint,
            Long reservedPriceVnd,
            Long reservedRewardVnd,
            Long reservedFeeVnd
    ) {}
}
