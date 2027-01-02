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
import vn.edu.hcmue.nckh.survey.dto.StartAttemptRequest;
import vn.edu.hcmue.nckh.survey.dto.SurveyAttemptResponse;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserRepository;
import vn.edu.hcmue.nckh.wallet.WalletService;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Transactional core for starting and abandoning survey attempts (S4-01).
 * Canonical lock DAG:
 * pg_advisory_xact_lock(student_quota) -> surveys (FOR UPDATE) -> participations (FOR UPDATE)
 * -> attempts (FOR UPDATE) -> wallets (id ASC) -> wallet_holds (FOR UPDATE).
 */
@Service
public class ParticipationTxService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;
    private static final Pattern CONTROL_CHAR_PATTERN = Pattern.compile("[\\p{Cntrl}]");

    private final SurveyRepository surveyRepository;
    private final UserRepository userRepository;
    private final WalletService walletService;
    private final AuditLogService auditLogService;
    private final AttemptExpiryService attemptExpiryService;
    private final ParticipationPolicy policy;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public ParticipationTxService(
            SurveyRepository surveyRepository,
            UserRepository userRepository,
            WalletService walletService,
            AuditLogService auditLogService,
            AttemptExpiryService attemptExpiryService,
            ParticipationPolicy policy,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper
    ) {
        this.surveyRepository = surveyRepository;
        this.userRepository = userRepository;
        this.walletService = walletService;
        this.auditLogService = auditLogService;
        this.attemptExpiryService = attemptExpiryService;
        this.policy = policy;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public SurveyAttemptResponse startAttemptTx(
            long surveyId,
            long studentId,
            StartAttemptRequest request,
            String clientIp
    ) {
        if (request != null && !request.unknownFields().isEmpty()) {
            String sanitized = GlobalExceptionHandler.sanitizeFieldName(request.unknownFields().get(0));
            String message = sanitized.isEmpty()
                    ? "Dữ liệu yêu cầu chứa trường không được hỗ trợ khi bắt đầu lượt làm."
                    : "Trường '" + sanitized + "' không được hỗ trợ khi bắt đầu lượt làm.";
            throw new BusinessException(message, HttpStatus.BAD_REQUEST, "UNSUPPORTED_FIELD");
        }
        String idempotencyKey = normalizeOptionalIdempotencyKey(request == null ? null : request.idempotencyKey());

        // 1. Serialize quota checks per student across concurrent starts
        acquireAdvisoryLock("hcmue_part_quota:" + studentId);

        // 2. Lock target survey before participations/attempts/wallets/wallet_holds
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát.", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));
        User student = userRepository.findById(studentId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy người dùng.", HttpStatus.NOT_FOUND, "USER_NOT_FOUND"));

        Instant opNow = policy.getDbNowMicros();

        // 3. Inline release overdue attempts on this locked survey so slots & holds are fresh
        attemptExpiryService.expireOverdueForLockedSurvey(survey, opNow);

        // 4. Idempotency replay check (same student + survey + key)
        if (idempotencyKey != null) {
            SurveyAttemptResponse replay = findAttemptByIdempotencyKey(studentId, surveyId, idempotencyKey, opNow);
            if (replay != null) {
                return replay;
            }
        }

        // 5. Status, ownership (creator or research group owner), deadline, and duplicate submission guards
        if (!"ACTIVE".equalsIgnoreCase(survey.getStatus())) {
            throw new BusinessException(
                    "Khảo sát hiện không ở trạng thái đang mở (ACTIVE) nên chưa thể bắt đầu lượt làm.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_NOT_ACTIVE
            );
        }
        if (isSurveyOrGroupOwner(survey, studentId)) {
            throw new BusinessException(
                    "Chủ sở hữu khảo sát hoặc nhóm nghiên cứu không thể tự tham gia khảo sát của mình.",
                    HttpStatus.FORBIDDEN,
                    SurveyEligibilityEvaluator.BLOCK_OWN_SURVEY
            );
        }
        Instant surveyDeadline = survey.getDeadlineAt() == null
                ? null
                : survey.getDeadlineAt().truncatedTo(ChronoUnit.MICROS);
        if (surveyDeadline != null && !surveyDeadline.isAfter(opNow)) {
            throw new BusinessException(
                    "Khảo sát đã quá hạn chót thu thập phản hồi.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_DEADLINE_PASSED
            );
        }
        if (hasExistingSubmission(surveyId, studentId)) {
            throw new BusinessException(
                    "Bạn đã nộp phản hồi cho khảo sát này trước đó.",
                    HttpStatus.CONFLICT,
                    "ALREADY_SUBMITTED"
            );
        }

        // 6. Lock canonical participation row per (survey, student)
        jdbcTemplate.update(
                """
                INSERT INTO participations (survey_id, student_id, created_at, updated_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (survey_id, student_id) DO NOTHING
                """,
                surveyId,
                studentId,
                Timestamp.from(opNow),
                Timestamp.from(opNow)
        );
        Map<String, Object> participationRow = jdbcTemplate.queryForMap(
                "SELECT id, code_locked FROM participations WHERE survey_id = ? AND student_id = ? FOR UPDATE",
                surveyId,
                studentId
        );
        long participationId = ((Number) participationRow.get("id")).longValue();
        boolean codeLocked = Boolean.TRUE.equals(participationRow.get("code_locked"));
        if (codeLocked) {
            throw new BusinessException(
                    "Lượt tham gia khảo sát này đã bị tạm khóa do nhập sai mã nhiều lần. Vui lòng liên hệ quản trị viên.",
                    HttpStatus.FORBIDDEN,
                    "PARTICIPATION_CODE_LOCKED"
            );
        }

        Integer activeForParticipation = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attempts WHERE participation_id = ? AND state = ?",
                Integer.class,
                participationId,
                ParticipationPolicy.STATE_STARTED
        );
        if (activeForParticipation != null && activeForParticipation > 0) {
            throw new BusinessException(
                    "Bạn đang có một lượt làm còn hiệu lực cho khảo sát này. Vui lòng tiếp tục hoặc hủy lượt trước khi bắt đầu lại.",
                    HttpStatus.CONFLICT,
                    "ACTIVE_ATTEMPT_ALREADY_EXISTS"
            );
        }

        // 7. Capacity & self-declared profile eligibility (counting live ATT_STARTED + in-flight submissions)
        int inFlightSlots = policy.countInFlightSlotsForSurvey(surveyId, opNow);
        SurveyEligibilityResult eligibility = SurveyEligibilityEvaluator.evaluate(survey, student, opNow, inFlightSlots);
        if (!eligibility.acceptingParticipation()) {
            String blockReason = eligibility.participationBlockReason();
            if (SurveyEligibilityEvaluator.BLOCK_FULL.equals(blockReason)) {
                throw new BusinessException(
                        "Khảo sát hiện đã hết suất trống (bao gồm các suất đang được giữ).",
                        HttpStatus.CONFLICT,
                        SurveyEligibilityEvaluator.BLOCK_FULL
                );
            }
            if (SurveyEligibilityEvaluator.BLOCK_CRITERIA_NOT_MET.equals(blockReason)
                    || SurveyEligibilityEvaluator.BLOCK_PROFILE_INCOMPLETE.equals(blockReason)) {
                String message = eligibility.eligibilityReasons().isEmpty()
                        ? "Hồ sơ tự khai của bạn chưa đáp ứng điều kiện đối tượng của khảo sát."
                        : String.join(" ", eligibility.eligibilityReasons());
                throw new BusinessException(message, HttpStatus.FORBIDDEN, blockReason);
            }
            throw new BusinessException(
                    "Khảo sát hiện chưa sẵn sàng nhận thêm lượt tham gia.",
                    HttpStatus.CONFLICT,
                    blockReason == null ? "SURVEY_NOT_ACTIVE" : blockReason
            );
        }

        // 8. Anti-hoarding quotas (expiry and abandon never reset these counters)
        int concurrentActive = policy.countConcurrentActiveAttempts(studentId, opNow);
        if (concurrentActive >= policy.maxConcurrentAttempts()) {
            throw new BusinessException(
                    "Bạn đang giữ tối đa " + policy.maxConcurrentAttempts() + " lượt làm cùng lúc. Vui lòng hoàn thành hoặc hủy bớt lượt hiện tại.",
                    HttpStatus.CONFLICT,
                    "MAX_CONCURRENT_ATTEMPTS_REACHED"
            );
        }
        int dailyStarts = policy.countDailyStartsVn(studentId, opNow);
        if (dailyStarts >= policy.maxDailyStarts()) {
            throw new BusinessException(
                    "Bạn đã đạt giới hạn " + policy.maxDailyStarts() + " lượt bắt đầu trong ngày (giờ Việt Nam).",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "DAILY_PARTICIPATION_LIMIT_REACHED"
            );
        }
        int surveyStarts24h = policy.countSurveyStartsLast24h(studentId, surveyId, opNow);
        if (surveyStarts24h >= policy.maxSurveyStarts24h()) {
            throw new BusinessException(
                    "Bạn đã bắt đầu khảo sát này tối đa " + policy.maxSurveyStarts24h() + " lần trong 24 giờ qua. Vui lòng thử lại sau.",
                    HttpStatus.TOO_MANY_REQUESTS,
                    "SURVEY_RETRY_LIMIT_REACHED"
            );
        }

        // 9. Compute authoritative server TTL and minimum duration
        long ttlMinutes = Math.max((long) survey.getDurationMinutes() * 2L, policy.minTtlMinutes());
        Instant rawExpires = opNow.plus(Duration.ofMinutes(ttlMinutes)).truncatedTo(ChronoUnit.MICROS);
        Instant expiresAt = (surveyDeadline != null && surveyDeadline.isBefore(rawExpires))
                ? surveyDeadline
                : rawExpires;
        if (!expiresAt.isAfter(opNow.plusSeconds(policy.minRemainingSecondsForStart()))) {
            throw new BusinessException(
                    "Khảo sát sắp hết hạn chót (còn quá ít thời gian để bắt đầu lượt mới).",
                    HttpStatus.CONFLICT,
                    "SURVEY_DEADLINE_TOO_CLOSE"
            );
        }
        int minDurationSeconds = (survey.getDurationMinutes() * 60 + 1) / 2;

        // 10. Reserve P VND from survey_free -> attempt_reserved inside the same transaction
        Long holdId = survey.getApprovalHoldId();
        if (holdId == null) {
            throw new BusinessException(
                    "Khảo sát chưa có khoản tạm giữ ngân sách hợp lệ để cấp lượt làm.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_CONFIGURED"
            );
        }
        long priceVnd = survey.getPricePerResponse();
        long rewardVnd = survey.getRewardPerResponse();
        long feeVnd = survey.getPlatformFeePerResponse() != null
                ? survey.getPlatformFeePerResponse()
                : Math.subtractExact(priceVnd, rewardVnd);

        String attemptRef = policy.generateAttemptRef();
        long startJournalId = walletService.reserveAttemptBudget(
                survey.getCreatorId(),
                surveyId,
                holdId,
                priceVnd,
                studentId,
                attemptRef,
                survey.getTitle()
        );

        Integer maxSeq = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(sequence), 0) FROM attempts WHERE participation_id = ?",
                Integer.class,
                participationId
        );
        int nextSequence = (maxSeq == null ? 0 : maxSeq) + 1;

        Long attemptId = jdbcTemplate.queryForObject(
                """
                INSERT INTO attempts (
                    participation_id, survey_id, student_id, sequence, attempt_ref, state,
                    started_at, expires_at, min_duration_seconds,
                    reserved_price_vnd, reserved_reward_vnd, reserved_fee_vnd,
                    start_idempotency_key, start_journal_id, created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                participationId,
                surveyId,
                studentId,
                nextSequence,
                attemptRef,
                ParticipationPolicy.STATE_STARTED,
                Timestamp.from(opNow),
                Timestamp.from(expiresAt),
                minDurationSeconds,
                priceVnd,
                rewardVnd,
                feeVnd,
                idempotencyKey,
                startJournalId,
                Timestamp.from(opNow),
                Timestamp.from(opNow)
        );

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", surveyId);
        meta.put("participationId", participationId);
        meta.put("attemptId", attemptId);
        meta.put("attemptRef", attemptRef);
        meta.put("sequence", nextSequence);
        meta.put("expiresAt", expiresAt.toString());
        meta.put("reservedPriceVnd", priceVnd);
        meta.put("startJournalId", startJournalId);
        auditLogService.record(
                "SURVEY_ATTEMPT_STARTED",
                studentId,
                studentId,
                "Survey attempt started and slot reserved with TTL",
                clientIp,
                toJson(meta)
        );

        return loadAttemptResponseById(attemptId, opNow, dailyStarts + 1, concurrentActive + 1);
    }

    @Transactional
    public SurveyAttemptResponse abandonAttemptTx(
            long surveyId,
            long attemptId,
            long studentId,
            String clientIp
    ) {
        // Canonical lock order: surveys -> attempts -> wallets -> wallet_holds
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát.", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                SELECT id, participation_id, student_id, sequence, attempt_ref, state,
                       expires_at, reserved_price_vnd, start_journal_id
                FROM attempts
                WHERE id = ? AND survey_id = ?
                FOR UPDATE
                """,
                attemptId,
                surveyId
        );
        if (rows.isEmpty()) {
            throw new BusinessException("Không tìm thấy lượt làm khảo sát.", HttpStatus.NOT_FOUND, "ATTEMPT_NOT_FOUND");
        }
        Map<String, Object> row = rows.get(0);
        long ownerStudentId = ((Number) row.get("student_id")).longValue();
        if (ownerStudentId != studentId) {
            throw new BusinessException(
                    "Bạn không có quyền thao tác trên lượt làm của người dùng khác.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }

        String state = (String) row.get("state");
        if (ParticipationPolicy.STATE_EXPIRED.equals(state)) {
            throw new BusinessException(
                    "Lượt làm này đã hết hạn giữ suất và đã được giải phóng tự động.",
                    HttpStatus.CONFLICT,
                    "ATTEMPT_EXPIRED"
            );
        }
        if (!ParticipationPolicy.STATE_STARTED.equals(state)) {
            throw new BusinessException(
                    "Chỉ có thể hủy lượt làm đang ở trạng thái hoạt động (ATT_STARTED).",
                    HttpStatus.CONFLICT,
                    "ATTEMPT_NOT_ACTIVE"
            );
        }

        Instant opNow = policy.getDbNowMicros();
        Instant expiresAt = ((Timestamp) row.get("expires_at")).toInstant().truncatedTo(ChronoUnit.MICROS);
        if (!expiresAt.isAfter(opNow)) {
            throw new BusinessException(
                    "Lượt làm đã quá thời hạn giữ suất. Hệ thống đang giải phóng suất.",
                    HttpStatus.CONFLICT,
                    "ATTEMPT_EXPIRED"
            );
        }

        long participationId = ((Number) row.get("participation_id")).longValue();
        int sequence = ((Number) row.get("sequence")).intValue();
        String attemptRef = (String) row.get("attempt_ref");
        long reservedPriceVnd = ((Number) row.get("reserved_price_vnd")).longValue();
        Long startJournalId = row.get("start_journal_id") == null
                ? null
                : ((Number) row.get("start_journal_id")).longValue();

        Long releaseJournalId = null;
        if (startJournalId != null) {
            if (survey.getApprovalHoldId() == null) {
                throw new IllegalStateException(
                        "Cannot release reserved attempt #" + attemptId + ": survey #" + surveyId + " has null approval_hold_id"
                );
            }
            releaseJournalId = walletService.releaseAttemptBudget(
                    survey.getCreatorId(),
                    surveyId,
                    survey.getApprovalHoldId(),
                    reservedPriceVnd,
                    studentId,
                    attemptRef,
                    "Student abandoned"
            );
        }

        int updated = jdbcTemplate.update(
                """
                UPDATE attempts
                SET state = ?,
                    ended_at = ?,
                    end_reason = 'STUDENT_ABANDONED',
                    release_journal_id = ?,
                    updated_at = ?
                WHERE id = ? AND state = ?
                """,
                ParticipationPolicy.STATE_ABANDONED,
                Timestamp.from(opNow),
                releaseJournalId,
                Timestamp.from(opNow),
                attemptId,
                ParticipationPolicy.STATE_STARTED
        );
        if (updated != 1) {
            throw new BusinessException("Lượt làm không còn ở trạng thái hoạt động.", HttpStatus.CONFLICT, "ATTEMPT_NOT_ACTIVE");
        }

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", surveyId);
        meta.put("participationId", participationId);
        meta.put("attemptId", attemptId);
        meta.put("attemptRef", attemptRef);
        meta.put("sequence", sequence);
        meta.put("reservedPriceVnd", reservedPriceVnd);
        meta.put("releaseJournalId", releaseJournalId);
        auditLogService.record(
                "SURVEY_ATTEMPT_ABANDONED",
                studentId,
                studentId,
                "Survey attempt abandoned by student; slot and budget released (quota retained)",
                clientIp,
                toJson(meta)
        );

        int dailyStarts = policy.countDailyStartsVn(studentId, opNow);
        int concurrentActive = policy.countConcurrentActiveAttempts(studentId, opNow);
        return loadAttemptResponseById(attemptId, opNow, dailyStarts, concurrentActive);
    }

    private SurveyAttemptResponse findAttemptByIdempotencyKey(
            long studentId,
            long surveyId,
            String idempotencyKey,
            Instant serverNow
    ) {
        int dailyStarts = policy.countDailyStartsVn(studentId, serverNow);
        int concurrentActive = policy.countConcurrentActiveAttempts(studentId, serverNow);
        List<SurveyAttemptResponse> matches = jdbcTemplate.query(
                attemptSelectSql() + " WHERE a.student_id = ? AND a.survey_id = ? AND a.start_idempotency_key = ?",
                (rs, rowNum) -> policy.mapAttemptRow(rs, serverNow, dailyStarts, concurrentActive),
                studentId,
                surveyId,
                idempotencyKey
        );
        return matches.isEmpty() ? null : matches.get(0);
    }

    private SurveyAttemptResponse loadAttemptResponseById(
            long attemptId,
            Instant serverNow,
            int dailyStartsUsed,
            int concurrentActiveCount
    ) {
        return jdbcTemplate.queryForObject(
                attemptSelectSql() + " WHERE a.id = ?",
                (rs, rowNum) -> policy.mapAttemptRow(rs, serverNow, dailyStartsUsed, concurrentActiveCount),
                attemptId
        );
    }

    private boolean isSurveyOrGroupOwner(Survey survey, long userId) {
        if (survey.getCreatorId() != null && survey.getCreatorId().equals(userId)) {
            return true;
        }
        if (survey.getResearchGroupId() == null) {
            return false;
        }
        Integer ownsGroup = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM research_groups WHERE id = ? AND owner_user_id = ?",
                Integer.class,
                survey.getResearchGroupId(),
                userId
        );
        return ownsGroup != null && ownsGroup > 0;
    }

    private boolean hasExistingSubmission(long surveyId, long studentId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM submissions WHERE survey_id = ? AND student_id = ?",
                Integer.class,
                surveyId,
                studentId
        );
        return count != null && count > 0;
    }

    private void acquireAdvisoryLock(String lockKey) {
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                rs -> {
                    rs.next();
                    return null;
                },
                lockKey
        );
    }

    private static String normalizeOptionalIdempotencyKey(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH || CONTROL_CHAR_PATTERN.matcher(trimmed).find()) {
            throw new BusinessException(
                    "Khóa chống lặp (idempotencyKey) không hợp lệ (tối đa 128 ký tự, không chứa ký tự điều khiển).",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        return trimmed;
    }

    static String attemptSelectSql() {
        return """
                SELECT a.id,
                       a.participation_id,
                       a.survey_id,
                       s.title AS survey_title,
                       a.attempt_ref,
                       a.sequence,
                       a.state,
                       a.started_at,
                       a.expires_at,
                       a.min_duration_seconds,
                       a.reserved_reward_vnd,
                       s.external_form_url,
                       a.ended_at,
                       a.end_reason
                FROM attempts a
                JOIN surveys s ON s.id = a.survey_id
                """;
    }

    private String toJson(Map<String, Object> data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize attempt audit metadata", ex);
        }
    }
}
