package vn.edu.hcmue.nckh.survey;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.admin.dto.PagedResponse;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.pricing.PricingEngine;
import vn.edu.hcmue.nckh.survey.dto.CreatorDashboardResponse;
import vn.edu.hcmue.nckh.survey.dto.CreatorDashboardSummaryResponse;
import vn.edu.hcmue.nckh.survey.dto.CreatorSurveyDashboardItemResponse;
import vn.edu.hcmue.nckh.survey.dto.SurveyCatalogItemResponse;
import vn.edu.hcmue.nckh.survey.dto.SurveyResponse;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Read-only query service for the student-facing ACTIVE survey catalog,
 * enriched survey detail, and strictly owner-scoped creator dashboard (S3-05).
 */
@Service
public class SurveyDiscoveryService {

    private static final int MAX_PAGE = 100_000;
    private static final int MAX_PAGE_SIZE = 50;
    private static final int MAX_SEARCH_LENGTH = 200;
    private static final int MAX_FILTER_TEXT_LENGTH = 120;

    private static final Set<String> VALID_TIERS = Set.of("S", "M", "L");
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
    private static final Map<String, String> SORT_CLAUSES = Map.of(
            "newest", " ORDER BY s.approved_at DESC NULLS LAST, s.created_at DESC, s.id DESC",
            "reward_desc", " ORDER BY s.reward_per_response DESC, s.approved_at DESC NULLS LAST, s.id DESC",
            "duration_asc", " ORDER BY s.duration_minutes ASC, s.reward_per_response DESC, s.id DESC",
            "deadline_asc", " ORDER BY s.deadline_at ASC NULLS LAST, s.approved_at DESC NULLS LAST, s.id DESC"
    );

    private static final String PG_NORMALIZE_FACULTY =
            "LOWER(btrim(regexp_replace(normalize(s.target_faculty, NFC), '[[:space:]]+', ' ', 'g')))";
    private static final String PG_NORMALIZE_MAJOR =
            "LOWER(btrim(regexp_replace(normalize(s.target_major, NFC), '[[:space:]]+', ' ', 'g')))";

    private final SurveyRepository surveyRepository;
    private final UserRepository userRepository;
    private final JdbcTemplate jdbcTemplate;

    public SurveyDiscoveryService(
            SurveyRepository surveyRepository,
            UserRepository userRepository,
            JdbcTemplate jdbcTemplate
    ) {
        this.surveyRepository = surveyRepository;
        this.userRepository = userRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public PagedResponse<SurveyCatalogItemResponse> listActiveCatalog(
            User principal,
            int page,
            int size,
            String search,
            String faculty,
            String major,
            Integer academicYear,
            String pricingTier,
            Integer maxDurationMinutes,
            Long minRewardVnd,
            boolean eligibleOnly,
            String sort
    ) {
        User freshUser = loadFreshUser(principal.getId());
        Instant opNow = getDbNow();

        int safePage = clampPage(page);
        int safeSize = clampSize(size);
        long offset = (long) safePage * safeSize;

        validateCatalogFilters(academicYear, pricingTier, maxDurationMinutes, minRewardVnd);
        String orderBy = resolveSortClause(sort);

        StringBuilder where = new StringBuilder(" WHERE s.status = 'ACTIVE'");
        List<Object> params = new ArrayList<>();

        String trimmedSearch = trimAndCap(search, MAX_SEARCH_LENGTH);
        if (trimmedSearch != null) {
            String like = "%" + escapeLike(normalizeSearch(trimmedSearch)) + "%";
            where.append("""
                     AND (
                         LOWER(normalize(s.title, NFC)) LIKE ? ESCAPE '\\'
                         OR LOWER(normalize(COALESCE(s.description, ''), NFC)) LIKE ? ESCAPE '\\'
                         OR LOWER(normalize(COALESCE(rg.name, ''), NFC)) LIKE ? ESCAPE '\\'
                         OR LOWER(normalize(COALESCE(s.target_major, ''), NFC)) LIKE ? ESCAPE '\\'
                         OR LOWER(normalize(COALESCE(s.target_faculty, ''), NFC)) LIKE ? ESCAPE '\\'
                     )""");
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }

        String normalizedFaculty = SurveyEligibilityEvaluator.normalizeComparableText(
                trimAndCap(faculty, MAX_FILTER_TEXT_LENGTH)
        );
        if (normalizedFaculty != null) {
            where.append(" AND ").append(PG_NORMALIZE_FACULTY).append(" LIKE ? ESCAPE '\\'");
            params.add("%" + escapeLike(normalizedFaculty) + "%");
        }

        String normalizedMajor = SurveyEligibilityEvaluator.normalizeComparableText(
                trimAndCap(major, MAX_FILTER_TEXT_LENGTH)
        );
        if (normalizedMajor != null) {
            where.append(" AND ").append(PG_NORMALIZE_MAJOR).append(" LIKE ? ESCAPE '\\'");
            params.add("%" + escapeLike(normalizedMajor) + "%");
        }

        if (academicYear != null) {
            where.append(" AND s.target_academic_year = ?");
            params.add(academicYear);
        }

        if (pricingTier != null && !pricingTier.isBlank()) {
            where.append(" AND s.pricing_tier = ?");
            params.add(pricingTier.trim().toUpperCase(Locale.ROOT));
        }

        if (maxDurationMinutes != null) {
            where.append(" AND s.duration_minutes <= ?");
            params.add(maxDurationMinutes);
        }

        if (minRewardVnd != null) {
            where.append(" AND s.reward_per_response >= ?");
            params.add(minRewardVnd);
        }

        if (eligibleOnly) {
            appendEligibleOnlySql(where, params, freshUser, opNow);
        }

        Long total = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM surveys s
                LEFT JOIN research_groups rg ON rg.id = s.research_group_id
                """ + where,
                Long.class,
                params.toArray()
        );
        long totalElements = total == null ? 0L : total;

        List<Object> dataParams = new ArrayList<>();
        dataParams.add(Timestamp.from(opNow));
        dataParams.addAll(params);
        dataParams.add(safeSize);
        dataParams.add(offset);

        String selectSql = """
                SELECT s.id,
                       s.creator_id,
                       s.title,
                       s.description,
                       s.research_purpose,
                       s.consent_text,
                       s.external_form_url,
                       s.duration_minutes,
                       s.target_responses,
                       s.current_responses,
                       ((SELECT COUNT(*) FROM attempts a WHERE a.survey_id = s.id AND a.state = 'ATT_STARTED' AND a.expires_at > ?)
                         + (SELECT COUNT(*) FROM submissions sub WHERE sub.survey_id = s.id AND sub.status IN ('PENDING', 'MANUAL_REVIEW', 'REJECTED', 'DISPUTED'))) AS active_attempts,
                       s.reward_per_response,
                       s.pricing_tier,
                       s.status,
                       s.target_faculty,
                       s.target_major,
                       s.target_academic_year,
                       s.target_batch,
                       s.deadline_at,
                       s.approved_at,
                       s.created_at,
                       creator.full_name AS creator_display_name,
                       rg.name AS research_group_name,
                       rg.advisor_name AS research_group_advisor
                FROM surveys s
                JOIN users creator ON creator.id = s.creator_id
                LEFT JOIN research_groups rg ON rg.id = s.research_group_id
                """ + where + orderBy + " LIMIT ? OFFSET ?";

        List<SurveyCatalogItemResponse> items = jdbcTemplate.query(
                selectSql,
                (rs, rowNum) -> mapCatalogRow(rs, freshUser, opNow),
                dataParams.toArray()
        );

        int totalPages = totalElements == 0L ? 0 : (int) ((totalElements + safeSize - 1L) / safeSize);
        return new PagedResponse<>(items, safePage, safeSize, totalElements, totalPages);
    }

    @Transactional(readOnly = true)
    public SurveyResponse getSurveyDetail(Long surveyId, User principal, boolean verifiedAdmin) {
        Survey survey = surveyRepository.findById(surveyId)
                .orElseThrow(() -> new BusinessException(
                        "Không tìm thấy khảo sát",
                        HttpStatus.NOT_FOUND,
                        "SURVEY_NOT_FOUND"
                ));

        Instant opNow = getDbNow();
        boolean isCreator = survey.getCreatorId() != null && survey.getCreatorId().equals(principal.getId());
        if (!"ACTIVE".equalsIgnoreCase(survey.getStatus()) && !isCreator && !verifiedAdmin) {
            boolean allowPausedActiveAttempt = false;
            if ("PAUSED".equalsIgnoreCase(survey.getStatus())) {
                Integer callerActive = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM attempts WHERE survey_id = ? AND student_id = ? AND state = 'ATT_STARTED' AND expires_at > ?",
                        Integer.class,
                        surveyId,
                        principal.getId(),
                        Timestamp.from(opNow)
                );
                allowPausedActiveAttempt = callerActive != null && callerActive > 0;
            }
            if (!allowPausedActiveAttempt) {
                throw new BusinessException(
                        "Bạn không có quyền xem khảo sát này.",
                        HttpStatus.FORBIDDEN,
                        "ACCESS_DENIED"
                );
            }
        }

        User freshUser = loadFreshUser(principal.getId());
        Integer activeAttemptsObj = jdbcTemplate.queryForObject(
                """
                SELECT (SELECT COUNT(*) FROM attempts WHERE survey_id = ? AND state = 'ATT_STARTED' AND expires_at > ?)
                     + (SELECT COUNT(*) FROM submissions WHERE survey_id = ? AND status IN ('PENDING', 'MANUAL_REVIEW', 'REJECTED', 'DISPUTED'))
                """,
                Integer.class,
                surveyId,
                Timestamp.from(opNow),
                surveyId
        );
        int activeAttempts = activeAttemptsObj == null ? 0 : activeAttemptsObj;
        SurveyEligibilityResult eligibility = SurveyEligibilityEvaluator.evaluate(survey, freshUser, opNow, activeAttempts);

        DisplayMetadata display = loadDisplayMetadata(surveyId);
        return SurveyResponse.from(
                survey,
                isCreator || verifiedAdmin,
                eligibility,
                display.creatorDisplayName(),
                display.researchGroupName(),
                display.researchGroupAdvisor()
        );
    }

    @Transactional(readOnly = true)
    public CreatorDashboardResponse getCreatorDashboard(
            User principal,
            int page,
            int size,
            String statusFilter,
            String search
    ) {
        Long creatorId = principal.getId();
        Instant opNow = getDbNow();
        int safePage = clampPage(page);
        int safeSize = clampSize(size);
        long offset = (long) safePage * safeSize;

        String normalizedStatus = normalizeCreatorStatusFilter(statusFilter);
        CreatorDashboardSummaryResponse summary = loadCreatorSummary(creatorId);

        StringBuilder where = new StringBuilder(" WHERE s.creator_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(creatorId);

        if (!"ALL".equals(normalizedStatus)) {
            where.append(" AND s.status = ?");
            params.add(normalizedStatus);
        }

        String trimmedSearch = trimAndCap(search, MAX_SEARCH_LENGTH);
        if (trimmedSearch != null) {
            String like = "%" + escapeLike(normalizeSearch(trimmedSearch)) + "%";
            where.append("""
                     AND (
                         LOWER(normalize(s.title, NFC)) LIKE ? ESCAPE '\\'
                         OR LOWER(normalize(COALESCE(rg.name, ''), NFC)) LIKE ? ESCAPE '\\'
                         OR LOWER(normalize(COALESCE(s.target_major, ''), NFC)) LIKE ? ESCAPE '\\'
                         OR LOWER(normalize(COALESCE(s.target_faculty, ''), NFC)) LIKE ? ESCAPE '\\'
                     )""");
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }

        Long total = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM surveys s
                LEFT JOIN research_groups rg ON rg.id = s.research_group_id
                """ + where,
                Long.class,
                params.toArray()
        );
        long totalElements = total == null ? 0L : total;

        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(safeSize);
        dataParams.add(offset);

        List<CreatorSurveyDashboardItemResponse> items = jdbcTemplate.query(
                creatorSurveySelectSql() + where + " ORDER BY s.updated_at DESC, s.id DESC LIMIT ? OFFSET ?",
                (rs, rowNum) -> mapCreatorRow(rs, opNow),
                dataParams.toArray()
        );

        int totalPages = totalElements == 0L ? 0 : (int) ((totalElements + safeSize - 1L) / safeSize);
        PagedResponse<CreatorSurveyDashboardItemResponse> paged =
                new PagedResponse<>(items, safePage, safeSize, totalElements, totalPages);
        return new CreatorDashboardResponse(summary, paged);
    }

    /**
     * Strictly owner-only operational view of a survey (even if ACTIVE or requested by ADMIN).
     */
    @Transactional(readOnly = true)
    public CreatorSurveyDashboardItemResponse getCreatorSurveyDetail(Long surveyId, User principal) {
        Instant opNow = getDbNow();
        List<CreatorSurveyDashboardItemResponse> rows = jdbcTemplate.query(
                creatorSurveySelectSql() + " WHERE s.id = ?",
                (rs, rowNum) -> mapCreatorRow(rs, opNow),
                surveyId
        );
        if (rows.isEmpty()) {
            throw new BusinessException(
                    "Không tìm thấy khảo sát",
                    HttpStatus.NOT_FOUND,
                    "SURVEY_NOT_FOUND"
            );
        }
        CreatorSurveyDashboardItemResponse item = rows.get(0);
        if (item.creatorId() == null || !item.creatorId().equals(principal.getId())) {
            throw new BusinessException(
                    "Chỉ chủ sở hữu khảo sát mới có quyền xem chi tiết quản lý khảo sát này.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }
        return item;
    }

    private void appendEligibleOnlySql(
            StringBuilder where,
            List<Object> params,
            User user,
            Instant opNow
    ) {
        where.append(" AND s.creator_id <> ?");
        params.add(user.getId());

        where.append("""
                 AND (s.current_responses
                      + (SELECT COUNT(*) FROM attempts a WHERE a.survey_id = s.id AND a.state = 'ATT_STARTED' AND a.expires_at > ?)
                      + (SELECT COUNT(*) FROM submissions sub WHERE sub.survey_id = s.id AND sub.status IN ('PENDING', 'MANUAL_REVIEW', 'REJECTED', 'DISPUTED')))
                     < s.target_responses""");
        params.add(Timestamp.from(opNow));

        where.append(" AND (s.deadline_at IS NULL OR s.deadline_at > ?)");
        params.add(Timestamp.from(opNow));

        String userFaculty = SurveyEligibilityEvaluator.normalizeComparableText(user.getFacultyName());
        if (userFaculty == null) {
            where.append(" AND (s.target_faculty IS NULL OR ").append(PG_NORMALIZE_FACULTY).append(" = '')");
        } else {
            where.append(" AND (s.target_faculty IS NULL OR ")
                    .append(PG_NORMALIZE_FACULTY)
                    .append(" = '' OR ")
                    .append(PG_NORMALIZE_FACULTY)
                    .append(" = ?)");
            params.add(userFaculty);
        }

        String userMajor = SurveyEligibilityEvaluator.normalizeComparableText(user.getMajorName());
        if (userMajor == null) {
            where.append(" AND (s.target_major IS NULL OR ").append(PG_NORMALIZE_MAJOR).append(" = '')");
        } else {
            where.append(" AND (s.target_major IS NULL OR ")
                    .append(PG_NORMALIZE_MAJOR)
                    .append(" = '' OR ")
                    .append(PG_NORMALIZE_MAJOR)
                    .append(" = ?)");
            params.add(userMajor);
        }

        if (user.getAcademicYear() == null) {
            where.append(" AND s.target_academic_year IS NULL");
        } else {
            where.append(" AND (s.target_academic_year IS NULL OR s.target_academic_year = ?)");
            params.add(user.getAcademicYear());
        }

        if (user.getBatch() == null) {
            where.append(" AND s.target_batch IS NULL");
        } else {
            where.append(" AND (s.target_batch IS NULL OR s.target_batch = ?)");
            params.add(user.getBatch());
        }
    }

    private CreatorDashboardSummaryResponse loadCreatorSummary(Long creatorId) {
        long[] counts = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*),
                       COUNT(*) FILTER (WHERE status = 'DRAFT'),
                       COUNT(*) FILTER (WHERE status = 'PENDING_APPROVAL'),
                       COUNT(*) FILTER (WHERE status = 'ACTIVE'),
                       COUNT(*) FILTER (WHERE status = 'PAUSED'),
                       COUNT(*) FILTER (WHERE status = 'COMPLETED'),
                       COUNT(*) FILTER (WHERE status = 'CLOSED'),
                       COUNT(*) FILTER (WHERE status = 'REJECTED'),
                       COUNT(*) FILTER (WHERE status = 'CANCELLED'),
                       COALESCE(SUM(CASE WHEN status IN ('ACTIVE', 'PAUSED', 'COMPLETED', 'CLOSED') THEN target_responses ELSE 0 END), 0),
                       COALESCE(SUM(CASE WHEN status IN ('ACTIVE', 'PAUSED', 'COMPLETED', 'CLOSED') THEN current_responses ELSE 0 END), 0)
                FROM surveys
                WHERE creator_id = ?
                """,
                (rs, rowNum) -> new long[] {
                        rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4),
                        rs.getLong(5), rs.getLong(6), rs.getLong(7), rs.getLong(8),
                        rs.getLong(9), rs.getLong(10), rs.getLong(11)
                },
                creatorId
        );
        if (counts == null) {
            counts = new long[11];
        }

        long[] walletBalances = jdbcTemplate.query(
                """
                SELECT available_balance, pending_balance
                FROM wallets
                WHERE user_id = ? AND book_code = 'SIMULATED'
                """,
                rs -> rs.next() ? new long[] { rs.getLong(1), rs.getLong(2) } : new long[] { 0L, 0L },
                creatorId
        );
        if (walletBalances == null) {
            walletBalances = new long[] { 0L, 0L };
        }

        long[] holdTotals = jdbcTemplate.queryForObject(
                """
                SELECT COALESCE(SUM(wh.amount_vnd), 0),
                       COALESCE(SUM(wh.remaining_vnd), 0)
                FROM wallet_holds wh
                JOIN wallets w ON w.id = wh.wallet_id
                WHERE w.user_id = ?
                  AND w.book_code = 'SIMULATED'
                  AND wh.book_code = 'SIMULATED'
                  AND wh.status = 'ACTIVE'
                """,
                (rs, rowNum) -> new long[] { rs.getLong(1), rs.getLong(2) },
                creatorId
        );
        if (holdTotals == null) {
            holdTotals = new long[] { 0L, 0L };
        }

        return new CreatorDashboardSummaryResponse(
                counts[0],
                counts[1],
                counts[2],
                counts[3],
                counts[4],
                counts[5],
                counts[6],
                counts[7],
                counts[8],
                counts[9],
                counts[10],
                walletBalances[0],
                walletBalances[1],
                holdTotals[0],
                holdTotals[1],
                PricingEngine.RELEASE_MODE_SIMULATED
        );
    }

    private DisplayMetadata loadDisplayMetadata(Long surveyId) {
        return jdbcTemplate.query(
                """
                SELECT creator.full_name,
                       rg.name,
                       rg.advisor_name
                FROM surveys s
                JOIN users creator ON creator.id = s.creator_id
                LEFT JOIN research_groups rg ON rg.id = s.research_group_id
                WHERE s.id = ?
                """,
                rs -> rs.next()
                        ? new DisplayMetadata(rs.getString(1), rs.getString(2), rs.getString(3))
                        : new DisplayMetadata(null, null, null),
                surveyId
        );
    }

    private static String creatorSurveySelectSql() {
        return """
                SELECT s.id,
                       s.creator_id,
                       s.research_group_id,
                       rg.name AS research_group_name,
                       rg.advisor_name AS research_group_advisor,
                       s.title,
                       s.description,
                       s.research_purpose,
                       s.consent_text,
                       s.external_form_url,
                       s.duration_minutes,
                       s.target_responses,
                       s.current_responses,
                       s.price_per_response,
                       s.reward_per_response,
                       s.platform_fee_per_response,
                       s.total_budget,
                       s.pricing_tier,
                       s.pricing_config_version,
                       s.reward_rate_bps_snapshot,
                       s.pricing_snapshot_at,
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
                       s.approval_note,
                       s.approval_hold_id,
                       wh.status AS hold_status,
                       wh.amount_vnd AS hold_amount_vnd,
                       wh.remaining_vnd AS hold_remaining_vnd,
                       s.rejected_at,
                       s.rejection_reason,
                       s.cancelled_at,
                       s.paused_at,
                       s.resumed_at,
                       s.deadline_extended_at,
                       s.deadline_extension_count,
                       s.secret_completion_code,
                       s.created_at,
                       s.updated_at
                FROM surveys s
                LEFT JOIN research_groups rg ON rg.id = s.research_group_id
                LEFT JOIN wallet_holds wh ON wh.id = s.approval_hold_id AND wh.book_code = 'SIMULATED' AND wh.survey_id = s.id
                """;
    }

    private static SurveyCatalogItemResponse mapCatalogRow(
            ResultSet rs,
            User freshUser,
            Instant opNow
    ) throws SQLException {
        long creatorId = rs.getLong("creator_id");
        String status = rs.getString("status");
        int targetResponses = rs.getInt("target_responses");
        int currentResponses = rs.getInt("current_responses");
        int activeAttempts = rs.getInt("active_attempts");
        Instant deadlineAt = getInstant(rs, "deadline_at");
        String targetFaculty = rs.getString("target_faculty");
        String targetMajor = rs.getString("target_major");
        Integer targetAcademicYear = getNullableInt(rs, "target_academic_year");
        Integer targetBatch = getNullableInt(rs, "target_batch");

        SurveyEligibilityResult eligibility = SurveyEligibilityEvaluator.evaluate(
                creatorId,
                status,
                targetResponses,
                currentResponses,
                activeAttempts,
                deadlineAt,
                targetFaculty,
                targetMajor,
                targetAcademicYear,
                targetBatch,
                freshUser,
                opNow
        );

        return new SurveyCatalogItemResponse(
                rs.getLong("id"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("research_purpose"),
                rs.getString("consent_text"),
                rs.getString("external_form_url"),
                rs.getInt("duration_minutes"),
                targetResponses,
                currentResponses,
                eligibility.remainingSlots(),
                rs.getLong("reward_per_response"),
                rs.getString("pricing_tier"),
                status,
                targetFaculty,
                targetMajor,
                targetAcademicYear,
                targetBatch,
                deadlineAt,
                eligibility.deadlinePassed(),
                getInstant(rs, "approved_at"),
                getInstant(rs, "created_at"),
                rs.getString("creator_display_name"),
                rs.getString("research_group_name"),
                rs.getString("research_group_advisor"),
                eligibility.ownSurvey(),
                eligibility.eligibleByProfile(),
                eligibility.eligibilityReasons(),
                eligibility.acceptingParticipation(),
                eligibility.participationBlockReason(),
                PricingEngine.RELEASE_MODE_SIMULATED
        );
    }

    private static CreatorSurveyDashboardItemResponse mapCreatorRow(ResultSet rs, Instant opNow) throws SQLException {
        int targetResponses = rs.getInt("target_responses");
        int currentResponses = rs.getInt("current_responses");
        int remainingSlots = Math.max(0, targetResponses - currentResponses);
        Instant deadlineAt = getInstant(rs, "deadline_at");
        boolean deadlinePassed = deadlineAt != null && !deadlineAt.isAfter(opNow);

        long pricePerResponse = rs.getLong("price_per_response");
        long rewardPerResponse = rs.getLong("reward_per_response");
        Long platformFee = getNullableLong(rs, "platform_fee_per_response");
        if (platformFee == null) {
            platformFee = Math.subtractExact(pricePerResponse, rewardPerResponse);
        }

        return new CreatorSurveyDashboardItemResponse(
                rs.getLong("id"),
                rs.getLong("creator_id"),
                getNullableLong(rs, "research_group_id"),
                rs.getString("research_group_name"),
                rs.getString("research_group_advisor"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("research_purpose"),
                rs.getString("consent_text"),
                rs.getString("external_form_url"),
                rs.getInt("duration_minutes"),
                targetResponses,
                currentResponses,
                remainingSlots,
                pricePerResponse,
                rewardPerResponse,
                platformFee,
                rs.getLong("total_budget"),
                rs.getString("pricing_tier"),
                getNullableInt(rs, "pricing_config_version"),
                getNullableInt(rs, "reward_rate_bps_snapshot"),
                getInstant(rs, "pricing_snapshot_at"),
                rs.getString("status"),
                rs.getString("target_faculty"),
                rs.getString("target_major"),
                getNullableInt(rs, "target_academic_year"),
                getNullableInt(rs, "target_batch"),
                deadlineAt,
                deadlinePassed,
                getInstant(rs, "submitted_at"),
                getInstant(rs, "quote_confirmed_at"),
                getNullableLong(rs, "quote_confirmed_budget_vnd"),
                getInstant(rs, "approved_at"),
                rs.getString("approval_note"),
                getNullableLong(rs, "approval_hold_id"),
                rs.getString("hold_status"),
                getNullableLong(rs, "hold_amount_vnd"),
                getNullableLong(rs, "hold_remaining_vnd"),
                getInstant(rs, "rejected_at"),
                rs.getString("rejection_reason"),
                getInstant(rs, "cancelled_at"),
                getInstant(rs, "paused_at"),
                getInstant(rs, "resumed_at"),
                getInstant(rs, "deadline_extended_at"),
                getNullableInt(rs, "deadline_extension_count"),
                rs.getString("secret_completion_code"),
                PricingEngine.RELEASE_MODE_SIMULATED,
                getInstant(rs, "created_at"),
                getInstant(rs, "updated_at")
        );
    }

    private User loadFreshUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(
                        "Không tìm thấy người dùng.",
                        HttpStatus.NOT_FOUND,
                        "USER_NOT_FOUND"
                ));
    }

    private Instant getDbNow() {
        Timestamp ts = jdbcTemplate.queryForObject("SELECT clock_timestamp()", Timestamp.class);
        return ts == null ? Instant.now() : ts.toInstant();
    }

    private static void validateCatalogFilters(
            Integer academicYear,
            String pricingTier,
            Integer maxDurationMinutes,
            Long minRewardVnd
    ) {
        if (academicYear != null
                && (academicYear < SurveyValidationRules.ACADEMIC_YEAR_MIN
                || academicYear > SurveyValidationRules.ACADEMIC_YEAR_MAX)) {
            throw new BusinessException(
                    "Năm học lọc phải từ " + SurveyValidationRules.ACADEMIC_YEAR_MIN
                            + " đến " + SurveyValidationRules.ACADEMIC_YEAR_MAX + ".",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        if (pricingTier != null && !pricingTier.isBlank()) {
            String upper = pricingTier.trim().toUpperCase(Locale.ROOT);
            if (!VALID_TIERS.contains(upper)) {
                throw new BusinessException(
                        "Bậc khảo sát lọc phải là S, M hoặc L.",
                        HttpStatus.BAD_REQUEST,
                        "VALIDATION_ERROR"
                );
            }
        }
        if (maxDurationMinutes != null
                && (maxDurationMinutes < 1 || maxDurationMinutes > PricingEngine.MAX_SUPPORTED_DURATION_MINUTES)) {
            throw new BusinessException(
                    "Thời lượng tối đa phải từ 1 đến " + PricingEngine.MAX_SUPPORTED_DURATION_MINUTES + " phút.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        if (minRewardVnd != null && minRewardVnd < 0L) {
            throw new BusinessException(
                    "Mức thưởng tối thiểu không được âm.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
    }

    private static String resolveSortClause(String sort) {
        String key = (sort == null || sort.isBlank())
                ? "newest"
                : sort.trim().toLowerCase(Locale.ROOT);
        String clause = SORT_CLAUSES.get(key);
        if (clause == null) {
            throw new BusinessException(
                    "Tiêu chí sắp xếp không hợp lệ.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        return clause;
    }

    private static String normalizeCreatorStatusFilter(String statusFilter) {
        if (statusFilter == null || statusFilter.isBlank()) {
            return "ALL";
        }
        String upper = statusFilter.trim().toUpperCase(Locale.ROOT);
        if (!"ALL".equals(upper) && !VALID_STATUSES.contains(upper)) {
            throw new BusinessException(
                    "Trạng thái lọc khảo sát không hợp lệ.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        return upper;
    }

    private static int clampPage(int page) {
        return Math.max(0, Math.min(page, MAX_PAGE));
    }

    private static int clampSize(int size) {
        return Math.min(Math.max(1, size), MAX_PAGE_SIZE);
    }

    private static String trimAndCap(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }

    private static String normalizeSearch(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static Instant getInstant(ResultSet rs, String col) throws SQLException {
        Timestamp ts = rs.getTimestamp(col);
        return ts == null ? null : ts.toInstant();
    }

    private static Integer getNullableInt(ResultSet rs, String col) throws SQLException {
        int val = rs.getInt(col);
        return rs.wasNull() ? null : val;
    }

    private static Long getNullableLong(ResultSet rs, String col) throws SQLException {
        long val = rs.getLong(col);
        return rs.wasNull() ? null : val;
    }

    private record DisplayMetadata(
            String creatorDisplayName,
            String researchGroupName,
            String researchGroupAdvisor
    ) {}
}
