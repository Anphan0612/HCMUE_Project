package vn.edu.hcmue.nckh.survey;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.hcmue.nckh.admin.AuditLogService;
import vn.edu.hcmue.nckh.admin.dto.PagedResponse;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.survey.dto.AdminSurveyModerationResponse;
import vn.edu.hcmue.nckh.survey.dto.ApproveSurveyRequest;
import vn.edu.hcmue.nckh.survey.dto.RejectSurveyRequest;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.wallet.LedgerService;
import vn.edu.hcmue.nckh.wallet.SurveyBudgetHoldResult;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Atomic Admin survey moderation service (S3-04).
 *
 * Invariants:
 * - Only MFA-verified ADMIN may list/approve/reject; self-moderation is blocked (CANNOT_MODERATE_OWN_SURVEY).
 * - Approve holds budget and transitions PENDING_APPROVAL -> ACTIVE inside ONE database transaction.
 * - Insufficient balance or any failure after hold rolls back wallet, hold, journal, and status completely,
 *   and records SURVEY_APPROVAL_FAILED in a detached REQUIRES_NEW audit entry.
 * - Replaying the same idempotencyKey by the same admin on an already-ACTIVE survey returns the committed result
 *   without creating a second hold; concurrent or different-key replays return 409 SURVEY_NOT_PENDING_APPROVAL.
 * - Rejection requires a mandatory 10..500 char reason and performs zero wallet mutation (J0).
 */
@Service
public class AdminSurveyModerationService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_NOTE_LENGTH = 500;
    private static final int MIN_REJECT_REASON_LENGTH = 10;
    private static final int MAX_REJECT_REASON_LENGTH = 500;
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;

    private static final Set<String> VALID_STATUSES = Set.of(
            "DRAFT",
            "PENDING_APPROVAL",
            "ACTIVE",
            "PAUSED",
            "COMPLETED",
            "CLOSED",
            "REJECTED",
            "CANCELLED"
    );

    private static final Set<String> KNOWN_FORM_PROVIDERS = Set.of(
            "docs.google.com",
            "forms.gle",
            "forms.office.com",
            "forms.cloud.microsoft"
    );

    private final SurveyRepository surveyRepository;
    private final LedgerService ledgerService;
    private final AuditLogService auditLogService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public AdminSurveyModerationService(
            SurveyRepository surveyRepository,
            LedgerService ledgerService,
            AuditLogService auditLogService,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.surveyRepository = surveyRepository;
        this.ledgerService = ledgerService;
        this.auditLogService = auditLogService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional(readOnly = true)
    public PagedResponse<AdminSurveyModerationResponse> listSurveys(
            User currentUser,
            int page,
            int size,
            String statusFilter,
            String search
    ) {
        PrincipalAssertions.requireAdmin(currentUser);
        int safePage = Math.max(0, Math.min(page, 100_000));
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        long offset = (long) safePage * safeSize;

        String normalizedStatus = (statusFilter == null || statusFilter.isBlank())
                ? "PENDING_APPROVAL"
                : statusFilter.trim().toUpperCase(Locale.ROOT);

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (!"ALL".equals(normalizedStatus)) {
            if (!VALID_STATUSES.contains(normalizedStatus)) {
                throw new BusinessException(
                        "Trạng thái lọc khảo sát không hợp lệ.",
                        HttpStatus.BAD_REQUEST,
                        "VALIDATION_ERROR"
                );
            }
            where.append(" AND s.status = ?");
            params.add(normalizedStatus);
        }

        if (search != null && !search.isBlank()) {
            String trimmedSearch = search.trim();
            if (trimmedSearch.length() > 200) {
                trimmedSearch = trimmedSearch.substring(0, 200);
            }
            String like = "%" + escapeLike(trimmedSearch.toLowerCase(Locale.ROOT)) + "%";
            where.append(" AND (LOWER(s.title) LIKE ? ESCAPE '\\' OR LOWER(creator.email) LIKE ? ESCAPE '\\' OR LOWER(s.external_form_url) LIKE ? ESCAPE '\\')");
            params.add(like);
            params.add(like);
            params.add(like);
        }

        Long total = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM surveys s
                JOIN users creator ON creator.id = s.creator_id
                """ + where,
                Long.class,
                params.toArray()
        );
        long totalElements = total == null ? 0L : total;

        String orderBy = "PENDING_APPROVAL".equals(normalizedStatus)
                ? " ORDER BY s.submitted_at ASC NULLS LAST, s.id ASC"
                : " ORDER BY s.updated_at DESC, s.id DESC";

        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(safeSize);
        dataParams.add(offset);

        List<AdminSurveyModerationResponse> items = jdbcTemplate.query(
                moderationSelectSql() + where + orderBy + " LIMIT ? OFFSET ?",
                this::mapModerationRow,
                dataParams.toArray()
        );

        int totalPages = totalElements == 0L ? 0 : (int) ((totalElements + safeSize - 1L) / safeSize);
        return new PagedResponse<>(items, safePage, safeSize, totalElements, totalPages);
    }

    public AdminSurveyModerationResponse approveSurvey(
            User currentUser,
            Long surveyId,
            ApproveSurveyRequest request,
            String clientIp
    ) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        String idempotencyKey = requireIdempotencyKey(request.idempotencyKey());
        String note = normalizeOptionalNote(request.note());
        AtomicReference<Long> creatorIdRef = new AtomicReference<>(null);

        try {
            return transactionTemplate.execute(status -> {
                // Canonical lock order: survey_approve_idem -> surveys -> ledger_idem -> wallets -> wallet_holds
                acquireApprovalIdemLock(idempotencyKey);

                Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                        .orElseThrow(() -> new BusinessException(
                                "Không tìm thấy khảo sát.",
                                HttpStatus.NOT_FOUND,
                                "SURVEY_NOT_FOUND"
                        ));
                creatorIdRef.set(survey.getCreatorId());

                if (admin.getId().equals(survey.getCreatorId())) {
                    throw new BusinessException(
                            "Quản trị viên không được tự phê duyệt khảo sát do chính mình tạo.",
                            HttpStatus.FORBIDDEN,
                            "CANNOT_MODERATE_OWN_SURVEY"
                    );
                }

                // Idempotent replay on the same already-approved survey (zero double hold)
                if ("ACTIVE".equals(survey.getStatus())
                        && idempotencyKey.equals(survey.getApprovalIdempotencyKey())) {
                    if (admin.getId().equals(survey.getApprovedBy())) {
                        return loadModerationView(surveyId);
                    }
                    throw new BusinessException(
                            "Khóa chống lặp (idempotencyKey) đã được sử dụng bởi quản trị viên khác.",
                            HttpStatus.CONFLICT,
                            "IDEMPOTENCY_CONFLICT"
                    );
                }

                List<Long> conflictingIds = jdbcTemplate.queryForList(
                        "SELECT id FROM surveys WHERE approval_idempotency_key = ? AND id <> ?",
                        Long.class,
                        idempotencyKey,
                        surveyId
                );
                if (!conflictingIds.isEmpty()) {
                    throw new BusinessException(
                            "Khóa chống lặp (idempotencyKey) đã được sử dụng cho một khảo sát khác.",
                            HttpStatus.CONFLICT,
                            "IDEMPOTENCY_CONFLICT"
                    );
                }

                if (!"PENDING_APPROVAL".equals(survey.getStatus())) {
                    throw new BusinessException(
                            "Chỉ có thể phê duyệt khảo sát đang ở trạng thái Chờ duyệt (PENDING_APPROVAL).",
                            HttpStatus.CONFLICT,
                            "SURVEY_NOT_PENDING_APPROVAL"
                    );
                }

                Instant opNow = getDbNow();
                if (survey.getDeadlineAt() != null && !survey.getDeadlineAt().isAfter(opNow)) {
                    throw new BusinessException(
                            "Khảo sát đã quá hạn chót thu thập nên không thể phê duyệt xuất bản.",
                            HttpStatus.CONFLICT,
                            "SURVEY_DEADLINE_PASSED"
                    );
                }

                if (survey.getTotalBudget() == null || survey.getTotalBudget() <= 0L
                        || survey.getQuoteConfirmedAt() == null
                        || survey.getQuoteConfirmedBudgetVnd() == null
                        || !survey.getQuoteConfirmedBudgetVnd().equals(survey.getTotalBudget())) {
                    throw new BusinessException(
                            "Trạng thái báo giá ngân sách đã xác nhận của khảo sát không nhất quán.",
                            HttpStatus.CONFLICT,
                            "INVALID_SURVEY_QUOTE_STATE"
                    );
                }

                String holdBusinessKey = LedgerService.SYSTEM_IDEMPOTENCY_PREFIX + "survey-approval-hold:" + survey.getId();
                SurveyBudgetHoldResult hold = ledgerService.holdBudgetForSurveyApproval(
                        survey.getCreatorId(),
                        admin.getId(),
                        survey.getTotalBudget(),
                        survey.getId(),
                        survey.getTitle(),
                        holdBusinessKey
                );

                survey.setStatus("ACTIVE");
                survey.setApprovedAt(opNow);
                survey.setApprovedBy(admin.getId());
                survey.setApprovalNote(note);
                survey.setApprovalIdempotencyKey(idempotencyKey);
                survey.setApprovalHoldId(hold.holdId());
                survey.setApprovalJournalId(hold.journalId());
                survey.setUpdatedAt(opNow);
                surveyRepository.saveAndFlush(survey);

                Map<String, Object> auditMeta = new LinkedHashMap<>();
                auditMeta.put("surveyId", survey.getId());
                auditMeta.put("fromStatus", "PENDING_APPROVAL");
                auditMeta.put("toStatus", "ACTIVE");
                auditMeta.put("amountVnd", hold.amountVnd());
                auditMeta.put("holdId", hold.holdId());
                auditMeta.put("journalId", hold.journalId());
                auditMeta.put("referenceCode", hold.referenceCode());
                auditMeta.put("idempotencyKey", idempotencyKey);
                auditMeta.put("creatorBalanceAfterVnd", hold.creatorBalanceAfterVnd());
                auditMeta.put("bookCode", LedgerService.BOOK_SIMULATED);
                auditLogService.record(
                        "SURVEY_APPROVED",
                        admin.getId(),
                        survey.getCreatorId(),
                        note != null ? note : "Approved survey and held budget atomically",
                        clientIp,
                        toJson(auditMeta)
                );

                return loadModerationView(surveyId);
            });
        } catch (BusinessException ex) {
            recordApprovalFailureDetached(admin.getId(), creatorIdRef.get(), surveyId, idempotencyKey, ex.getErrorCode(), ex.getMessage(), clientIp);
            throw ex;
        } catch (RuntimeException ex) {
            recordApprovalFailureDetached(admin.getId(), creatorIdRef.get(), surveyId, idempotencyKey, "APPROVAL_TRANSACTION_ROLLED_BACK", "Transaction rolled back during survey approval", clientIp);
            throw ex;
        }
    }

    @Transactional
    public AdminSurveyModerationResponse rejectSurvey(
            User currentUser,
            Long surveyId,
            RejectSurveyRequest request,
            String clientIp
    ) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        String reason = requireRejectReason(request.reason());

        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException(
                        "Không tìm thấy khảo sát.",
                        HttpStatus.NOT_FOUND,
                        "SURVEY_NOT_FOUND"
                ));

        if (admin.getId().equals(survey.getCreatorId())) {
            throw new BusinessException(
                    "Quản trị viên không được tự từ chối khảo sát do chính mình tạo.",
                    HttpStatus.FORBIDDEN,
                    "CANNOT_MODERATE_OWN_SURVEY"
            );
        }

        if (!"PENDING_APPROVAL".equals(survey.getStatus())) {
            throw new BusinessException(
                    "Chỉ có thể từ chối khảo sát đang ở trạng thái Chờ duyệt (PENDING_APPROVAL).",
                    HttpStatus.CONFLICT,
                    "SURVEY_NOT_PENDING_APPROVAL"
            );
        }

        Instant opNow = getDbNow();
        survey.setStatus("REJECTED");
        survey.setRejectedAt(opNow);
        survey.setRejectedBy(admin.getId());
        survey.setRejectionReason(reason);
        survey.setUpdatedAt(opNow);
        surveyRepository.saveAndFlush(survey);

        Map<String, Object> auditMeta = new LinkedHashMap<>();
        auditMeta.put("surveyId", survey.getId());
        auditMeta.put("fromStatus", "PENDING_APPROVAL");
        auditMeta.put("toStatus", "REJECTED");
        auditMeta.put("totalBudget", survey.getTotalBudget());
        auditMeta.put("pricingConfigVersion", survey.getPricingConfigVersion());
        auditLogService.record(
                "SURVEY_REJECTED",
                admin.getId(),
                survey.getCreatorId(),
                reason,
                clientIp,
                toJson(auditMeta)
        );

        return loadModerationView(surveyId);
    }

    private void recordApprovalFailureDetached(
            Long adminId,
            Long creatorId,
            Long surveyId,
            String idempotencyKey,
            String errorCode,
            String detail,
            String clientIp
    ) {
        try {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("surveyId", surveyId);
            meta.put("idempotencyKey", idempotencyKey);
            meta.put("errorCode", errorCode);
            auditLogService.recordDetached(
                    "SURVEY_APPROVAL_FAILED",
                    adminId,
                    creatorId,
                    errorCode + ": " + (detail == null ? "" : detail),
                    clientIp,
                    toJson(meta)
            );
        } catch (Exception ignored) {
            // Never mask the original failure/rollback exception
        }
    }

    private AdminSurveyModerationResponse loadModerationView(Long surveyId) {
        return jdbcTemplate.queryForObject(
                moderationSelectSql() + " WHERE s.id = ?",
                this::mapModerationRow,
                surveyId
        );
    }

    private static String moderationSelectSql() {
        return """
                SELECT s.id,
                       s.creator_id,
                       creator.email AS creator_email,
                       creator.full_name AS creator_full_name,
                       COALESCE(w.available_balance, 0) AS creator_available_balance_vnd,
                       s.research_group_id,
                       s.title,
                       s.description,
                       s.research_purpose,
                       s.consent_text,
                       s.external_form_url,
                       s.duration_minutes,
                       s.target_responses,
                       s.price_per_response,
                       s.reward_per_response,
                       COALESCE(s.platform_fee_per_response, s.price_per_response - s.reward_per_response) AS platform_fee_per_response,
                       s.total_budget,
                       s.pricing_tier,
                       s.pricing_config_version,
                       s.reward_rate_bps_snapshot,
                       s.status,
                       s.target_faculty,
                       s.target_major,
                       s.target_academic_year,
                       s.target_batch,
                       s.deadline_at,
                       s.submitted_at,
                       s.quote_confirmed_at,
                       s.quote_confirmed_budget_vnd,
                       s.approved_at,
                       s.approved_by,
                       approver.email AS approved_by_email,
                       s.approval_note,
                       s.approval_hold_id,
                       s.approval_journal_id,
                       s.rejected_at,
                       s.rejected_by,
                       rejector.email AS rejected_by_email,
                       s.rejection_reason,
                       s.created_at,
                       s.updated_at
                FROM surveys s
                JOIN users creator ON creator.id = s.creator_id
                LEFT JOIN wallets w ON w.user_id = s.creator_id AND w.book_code = 'SIMULATED'
                LEFT JOIN users approver ON approver.id = s.approved_by
                LEFT JOIN users rejector ON rejector.id = s.rejected_by
                """;
    }

    private AdminSurveyModerationResponse mapModerationRow(ResultSet rs, int rowNum) throws SQLException {
        String formUrl = rs.getString("external_form_url");
        String host = extractHost(formUrl);
        boolean knownProvider = host != null && KNOWN_FORM_PROVIDERS.contains(host);
        boolean punycodeHost = isPunycodeHost(host);

        return new AdminSurveyModerationResponse(
                rs.getLong("id"),
                rs.getLong("creator_id"),
                rs.getString("creator_email"),
                rs.getString("creator_full_name"),
                rs.getLong("creator_available_balance_vnd"),
                getNullableLong(rs, "research_group_id"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("research_purpose"),
                rs.getString("consent_text"),
                formUrl,
                host,
                knownProvider,
                punycodeHost,
                rs.getInt("duration_minutes"),
                rs.getInt("target_responses"),
                rs.getLong("price_per_response"),
                rs.getLong("reward_per_response"),
                rs.getLong("platform_fee_per_response"),
                rs.getLong("total_budget"),
                rs.getString("pricing_tier"),
                getNullableInt(rs, "pricing_config_version"),
                getNullableInt(rs, "reward_rate_bps_snapshot"),
                rs.getString("status"),
                rs.getString("target_faculty"),
                rs.getString("target_major"),
                getNullableInt(rs, "target_academic_year"),
                getNullableInt(rs, "target_batch"),
                getInstant(rs, "deadline_at"),
                getInstant(rs, "submitted_at"),
                getInstant(rs, "quote_confirmed_at"),
                getNullableLong(rs, "quote_confirmed_budget_vnd"),
                getInstant(rs, "approved_at"),
                getNullableLong(rs, "approved_by"),
                rs.getString("approved_by_email"),
                rs.getString("approval_note"),
                getNullableLong(rs, "approval_hold_id"),
                getNullableLong(rs, "approval_journal_id"),
                getInstant(rs, "rejected_at"),
                getNullableLong(rs, "rejected_by"),
                rs.getString("rejected_by_email"),
                rs.getString("rejection_reason"),
                ledgerService.getReleaseMode(),
                getInstant(rs, "created_at"),
                getInstant(rs, "updated_at")
        );
    }

    private void acquireApprovalIdemLock(String idempotencyKey) {
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                rs -> {
                    rs.next();
                    return null;
                },
                "hcmue_survey_approve_idem:" + idempotencyKey
        );
    }

    private static boolean isPunycodeHost(String host) {
        if (host == null) {
            return false;
        }
        for (String label : host.split("\\.")) {
            if (label.startsWith("xn--")) {
                return true;
            }
        }
        return false;
    }

    private Instant getDbNow() {
        Timestamp ts = jdbcTemplate.queryForObject("SELECT clock_timestamp()", Timestamp.class);
        return ts == null ? Instant.now() : ts.toInstant();
    }

    private String toJson(Map<String, Object> metadata) {
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize moderation audit metadata", ex);
        }
    }

    private static String extractHost(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        try {
            String host = URI.create(rawUrl.trim()).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String requireIdempotencyKey(String key) {
        String trimmed = key == null ? "" : key.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new BusinessException(
                    "Khóa chống lặp (idempotencyKey) phải từ 1 đến 128 ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        return trimmed;
    }

    private static String normalizeOptionalNote(String note) {
        if (note == null) {
            return null;
        }
        String trimmed = note.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_NOTE_LENGTH) {
            throw new BusinessException(
                    "Ghi chú phê duyệt không được vượt quá " + MAX_NOTE_LENGTH + " ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        return trimmed;
    }

    private static String requireRejectReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < MIN_REJECT_REASON_LENGTH || trimmed.length() > MAX_REJECT_REASON_LENGTH) {
            throw new BusinessException(
                    "Lý do từ chối khảo sát phải từ " + MIN_REJECT_REASON_LENGTH + " đến " + MAX_REJECT_REASON_LENGTH + " ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        return trimmed;
    }

    private static String escapeLike(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static Long getNullableLong(ResultSet rs, String col) throws SQLException {
        long val = rs.getLong(col);
        return rs.wasNull() ? null : val;
    }

    private static Integer getNullableInt(ResultSet rs, String col) throws SQLException {
        int val = rs.getInt(col);
        return rs.wasNull() ? null : val;
    }

    private static Instant getInstant(ResultSet rs, String col) throws SQLException {
        Timestamp ts = rs.getTimestamp(col);
        return ts == null ? null : ts.toInstant();
    }
}
