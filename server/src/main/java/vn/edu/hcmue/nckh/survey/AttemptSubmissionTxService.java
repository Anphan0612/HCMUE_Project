package vn.edu.hcmue.nckh.survey;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.admin.AuditLogService;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.common.exception.GlobalExceptionHandler;
import vn.edu.hcmue.nckh.pricing.PricingEngine;
import vn.edu.hcmue.nckh.survey.dto.AttemptSubmissionResponse;
import vn.edu.hcmue.nckh.survey.dto.SubmitAttemptRequest;
import vn.edu.hcmue.nckh.wallet.WalletService;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Transactional core for S4-02 attempt-backed completion code verification & JP submission posting.
 *
 * Canonical lock DAG: surveys (FOR UPDATE) -> attempts (FOR UPDATE) -> participations (FOR UPDATE)
 * -> wallets (id ASC) -> wallet_holds (FOR UPDATE).
 *
 * Wrong-code increments and code-lock transitions return outcome records rather than throwing inside
 * the transaction so PostgreSQL commits the persistent attempt counter and hold release cleanly.
 */
@Service
public class AttemptSubmissionTxService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;
    private static final Pattern CONTROL_CHAR_PATTERN = Pattern.compile("[\\p{Cntrl}]");
    private static final Pattern COMPLETION_CODE_FORMAT = Pattern.compile("^[A-Za-z0-9_-]{6,100}$");
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final long AUTO_APPROVE_HOURS = 72L;

    public sealed interface SubmitAttemptOutcome permits Submitted, WrongCode, CodeLocked, ExpiredOnSubmit {}
    public record Submitted(AttemptSubmissionResponse response) implements SubmitAttemptOutcome {}
    public record WrongCode(int attemptsUsed, int attemptsRemaining, int allowedAttempts) implements SubmitAttemptOutcome {}
    public record CodeLocked(int attemptsUsed, int allowedAttempts) implements SubmitAttemptOutcome {}
    public record ExpiredOnSubmit() implements SubmitAttemptOutcome {}

    private final SurveyRepository surveyRepository;
    private final WalletService walletService;
    private final AuditLogService auditLogService;
    private final ParticipationPolicy policy;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final String hmacSecret;

    public AttemptSubmissionTxService(
            SurveyRepository surveyRepository,
            WalletService walletService,
            AuditLogService auditLogService,
            ParticipationPolicy policy,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            @Value("${app.auth.session-hmac-secret}") String hmacSecret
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
    }

    @Transactional
    public SubmitAttemptOutcome submitAttemptTx(
            long surveyId,
            long attemptId,
            long studentId,
            SubmitAttemptRequest request,
            String clientIp
    ) {
        if (request != null && !request.unknownFields().isEmpty()) {
            String sanitized = GlobalExceptionHandler.sanitizeFieldName(request.unknownFields().get(0));
            String message = sanitized.isEmpty()
                    ? "Dữ liệu yêu cầu chứa trường không được hỗ trợ khi nộp mã xác nhận."
                    : "Trường '" + sanitized + "' không được hỗ trợ khi nộp mã xác nhận.";
            throw new BusinessException(message, HttpStatus.BAD_REQUEST, "UNSUPPORTED_FIELD");
        }

        String idempotencyKey = normalizeOptionalIdempotencyKey(request == null ? null : request.idempotencyKey());
        String rawCode = request == null ? null : request.completionCode();
        String normalizedCode = rawCode == null ? "" : rawCode.trim();
        // Format pre-check BEFORE locking or decrementing code budget
        if (!COMPLETION_CODE_FORMAT.matcher(normalizedCode).matches()) {
            throw new BusinessException(
                    "Mã xác nhận hoàn thành phải gồm 6–100 ký tự chữ, số, dấu gạch ngang (-) hoặc gạch dưới (_). Lượt thử của bạn chưa bị trừ.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_CODE_FORMAT"
            );
        }
        String normalizedUpperCode = normalizedCode.toUpperCase(Locale.ROOT);
        String requestFingerprint = computeHmacHex("ATTEMPT-SUBMIT-IDEM-V1|" + surveyId + "|" + attemptId + "|" + normalizedUpperCode);

        // Canonical lock order: surveys -> attempts -> participations -> wallets (id ASC) -> wallet_holds
        Survey survey = surveyRepository.findByIdForUpdate(surveyId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát.", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));

        List<Map<String, Object>> attemptRows = jdbcTemplate.queryForList(
                """
                SELECT id, participation_id, student_id, attempt_ref, state,
                       started_at, expires_at, min_duration_seconds,
                       reserved_price_vnd, reserved_reward_vnd, reserved_fee_vnd, start_journal_id
                FROM attempts
                WHERE id = ? AND survey_id = ?
                FOR UPDATE
                """,
                attemptId,
                surveyId
        );
        if (attemptRows.isEmpty()) {
            throw new BusinessException("Không tìm thấy lượt làm khảo sát.", HttpStatus.NOT_FOUND, "ATTEMPT_NOT_FOUND");
        }
        Map<String, Object> attemptRow = attemptRows.get(0);
        long ownerStudentId = ((Number) attemptRow.get("student_id")).longValue();
        if (ownerStudentId != studentId) {
            throw new BusinessException(
                    "Bạn không có quyền nộp mã cho lượt làm của người dùng khác.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }

        long participationId = ((Number) attemptRow.get("participation_id")).longValue();
        Map<String, Object> participationRow = jdbcTemplate.queryForMap(
                """
                SELECT code_attempts_used, failed_code_attempts, allowed_code_attempts, code_locked
                FROM participations
                WHERE id = ?
                FOR UPDATE
                """,
                participationId
        );
        int codeAttemptsUsed = ((Number) participationRow.get("code_attempts_used")).intValue();
        int failedCodeAttempts = ((Number) participationRow.get("failed_code_attempts")).intValue();
        int allowedCodeAttempts = ((Number) participationRow.get("allowed_code_attempts")).intValue();
        boolean codeLocked = Boolean.TRUE.equals(participationRow.get("code_locked"));

        Instant opNow = policy.getDbNowMicros();

        // Idempotent replay check before state guards (covers both valid submissions and wrong-code/lockout outcomes)
        if (idempotencyKey != null) {
            List<Map<String, Object>> existingSub = jdbcTemplate.queryForList(
                    """
                    SELECT id, submit_request_fingerprint
                    FROM submissions
                    WHERE student_id = ? AND attempt_id = ? AND submit_idempotency_key = ?
                    """,
                    studentId,
                    attemptId,
                    idempotencyKey
            );
            if (!existingSub.isEmpty()) {
                String storedFingerprint = (String) existingSub.get(0).get("submit_request_fingerprint");
                if (storedFingerprint == null || !constantTimeEqualsHex(storedFingerprint, requestFingerprint)) {
                    throw new BusinessException(
                            "Khóa chống lặp (idempotencyKey) đã được dùng với mã xác nhận khác.",
                            HttpStatus.CONFLICT,
                            "IDEMPOTENCY_CONFLICT"
                    );
                }
                long existingSubId = ((Number) existingSub.get(0).get("id")).longValue();
                return new Submitted(loadSubmissionResponse(existingSubId, survey.getTitle(), opNow));
            }

            List<Map<String, Object>> existingCodeOutcome = jdbcTemplate.queryForList(
                    """
                    SELECT request_fingerprint, outcome, attempts_used, attempts_remaining, allowed_attempts
                    FROM attempt_code_idempotency
                    WHERE student_id = ? AND attempt_id = ? AND idempotency_key = ?
                    """,
                    studentId,
                    attemptId,
                    idempotencyKey
            );
            if (!existingCodeOutcome.isEmpty()) {
                Map<String, Object> prev = existingCodeOutcome.get(0);
                String storedFingerprint = (String) prev.get("request_fingerprint");
                if (storedFingerprint == null || !constantTimeEqualsHex(storedFingerprint, requestFingerprint)) {
                    throw new BusinessException(
                            "Khóa chống lặp (idempotencyKey) đã được dùng với mã xác nhận khác.",
                            HttpStatus.CONFLICT,
                            "IDEMPOTENCY_CONFLICT"
                    );
                }
                String outcome = (String) prev.get("outcome");
                int used = ((Number) prev.get("attempts_used")).intValue();
                int remaining = ((Number) prev.get("attempts_remaining")).intValue();
                int allowed = ((Number) prev.get("allowed_attempts")).intValue();
                if ("CODE_LOCKED".equals(outcome)) {
                    return new CodeLocked(used, allowed);
                }
                return new WrongCode(used, remaining, allowed);
            }
        }

        // ACTIVE and PAUSED both permit already-started live attempts to finish within TTL (WORKFLOW_STATE_MACHINE §3)
        if (!"ACTIVE".equalsIgnoreCase(survey.getStatus()) && !"PAUSED".equalsIgnoreCase(survey.getStatus())) {
            throw new BusinessException(
                    "Khảo sát hiện không nhận nộp xác nhận.",
                    HttpStatus.CONFLICT,
                    SurveyEligibilityEvaluator.BLOCK_NOT_ACTIVE
            );
        }

        Integer existingSubmissionCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM submissions WHERE participation_id = ? OR (survey_id = ? AND student_id = ?)",
                Integer.class,
                participationId,
                surveyId,
                studentId
        );
        if (existingSubmissionCount != null && existingSubmissionCount > 0) {
            throw new BusinessException(
                    "Bạn đã nộp phản hồi cho khảo sát này trước đó.",
                    HttpStatus.CONFLICT,
                    "ALREADY_SUBMITTED"
            );
        }

        String attemptState = (String) attemptRow.get("state");
        if (codeLocked || ParticipationPolicy.STATE_CODE_LOCKED.equals(attemptState)) {
            throw new BusinessException(
                    "Lượt tham gia khảo sát đã bị khóa do nhập sai mã xác nhận quá số lần cho phép.",
                    HttpStatus.FORBIDDEN,
                    "PARTICIPATION_CODE_LOCKED"
            );
        }
        if (ParticipationPolicy.STATE_EXPIRED.equals(attemptState)) {
            throw new BusinessException(
                    "Lượt làm đã quá thời hạn giữ suất nên không thể nộp mã.",
                    HttpStatus.CONFLICT,
                    "ATTEMPT_EXPIRED"
            );
        }
        if (ParticipationPolicy.STATE_SUBMITTED.equals(attemptState)) {
            throw new BusinessException(
                    "Lượt làm này đã được nộp trước đó.",
                    HttpStatus.CONFLICT,
                    "ALREADY_SUBMITTED"
            );
        }
        if (!ParticipationPolicy.STATE_STARTED.equals(attemptState)) {
            throw new BusinessException(
                    "Chỉ có thể nộp mã trên lượt làm đang mở (ATT_STARTED).",
                    HttpStatus.CONFLICT,
                    "ATTEMPT_NOT_ACTIVE"
            );
        }

        Instant startedAt = ((Timestamp) attemptRow.get("started_at")).toInstant().truncatedTo(ChronoUnit.MICROS);
        Instant expiresAt = ((Timestamp) attemptRow.get("expires_at")).toInstant().truncatedTo(ChronoUnit.MICROS);
        if (!expiresAt.isAfter(opNow)) {
            return new ExpiredOnSubmit();
        }

        String expectedCode = survey.getSecretCompletionCode();
        if (expectedCode == null || expectedCode.isBlank()) {
            throw new BusinessException(
                    "Khảo sát chưa được cấu hình mã xác nhận hoàn thành.",
                    HttpStatus.CONFLICT,
                    "COMPLETION_CODE_NOT_CONFIGURED"
            );
        }
        Long approvalHoldId = survey.getApprovalHoldId();
        if (approvalHoldId == null) {
            throw new BusinessException(
                    "Khảo sát chưa có khoản tạm giữ ngân sách hợp lệ.",
                    HttpStatus.CONFLICT,
                    "SURVEY_HOLD_NOT_CONFIGURED"
            );
        }

        String attemptRef = (String) attemptRow.get("attempt_ref");
        int minDurationSeconds = ((Number) attemptRow.get("min_duration_seconds")).intValue();
        long reservedPriceVnd = ((Number) attemptRow.get("reserved_price_vnd")).longValue();
        long reservedRewardVnd = ((Number) attemptRow.get("reserved_reward_vnd")).longValue();
        long reservedFeeVnd = ((Number) attemptRow.get("reserved_fee_vnd")).longValue();
        Long startJournalId = attemptRow.get("start_journal_id") == null
                ? null
                : ((Number) attemptRow.get("start_journal_id")).longValue();

        // Constant-time completion code comparison (never logs or stores raw code)
        boolean matched = constantTimeEqualsIgnoreCase(expectedCode.trim(), normalizedUpperCode);
        if (!matched) {
            int nextUsed = codeAttemptsUsed + 1;
            int nextFailed = failedCodeAttempts + 1;
            if (nextUsed >= allowedCodeAttempts) {
                jdbcTemplate.update(
                        """
                        UPDATE participations
                        SET code_attempts_used = ?,
                            failed_code_attempts = ?,
                            code_locked = TRUE,
                            code_locked_at = ?,
                            updated_at = ?
                        WHERE id = ?
                        """,
                        nextUsed,
                        nextFailed,
                        Timestamp.from(opNow),
                        Timestamp.from(opNow),
                        participationId
                );

                Long releaseJournalId = null;
                if (startJournalId != null) {
                    releaseJournalId = walletService.releaseAttemptBudget(
                            survey.getCreatorId(),
                            surveyId,
                            approvalHoldId,
                            reservedPriceVnd,
                            studentId,
                            attemptRef,
                            "Code budget exhausted"
                    );
                }

                int lockedRows = jdbcTemplate.update(
                        """
                        UPDATE attempts
                        SET state = ?,
                            ended_at = ?,
                            end_reason = 'CODE_BUDGET_EXHAUSTED',
                            release_journal_id = ?,
                            updated_at = ?
                        WHERE id = ? AND state = ?
                        """,
                        ParticipationPolicy.STATE_CODE_LOCKED,
                        Timestamp.from(opNow),
                        releaseJournalId,
                        Timestamp.from(opNow),
                        attemptId,
                        ParticipationPolicy.STATE_STARTED
                );
                if (lockedRows != 1) {
                    throw new IllegalStateException("Expected attempt #" + attemptId + " to transition to ATT_CODE_LOCKED");
                }

                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("surveyId", surveyId);
                meta.put("participationId", participationId);
                meta.put("attemptId", attemptId);
                meta.put("attemptRef", attemptRef);
                meta.put("attemptsUsed", nextUsed);
                meta.put("allowedAttempts", allowedCodeAttempts);
                meta.put("releaseJournalId", releaseJournalId);
                auditLogService.record(
                        "PARTICIPATION_CODE_LOCKED",
                        studentId,
                        studentId,
                        "Participation locked after exhausting completion code attempts; slot and budget released",
                        clientIp,
                        toJson(meta)
                );
                if (idempotencyKey != null) {
                    jdbcTemplate.update(
                            """
                            INSERT INTO attempt_code_idempotency (
                                student_id, attempt_id, idempotency_key, request_fingerprint,
                                outcome, attempts_used, attempts_remaining, allowed_attempts, created_at
                            )
                            VALUES (?, ?, ?, ?, 'CODE_LOCKED', ?, 0, ?, ?)
                            """,
                            studentId,
                            attemptId,
                            idempotencyKey,
                            requestFingerprint,
                            nextUsed,
                            allowedCodeAttempts,
                            Timestamp.from(opNow)
                    );
                }
                return new CodeLocked(nextUsed, allowedCodeAttempts);
            }

            jdbcTemplate.update(
                    """
                    UPDATE participations
                    SET code_attempts_used = ?,
                        failed_code_attempts = ?,
                        updated_at = ?
                    WHERE id = ?
                    """,
                    nextUsed,
                    nextFailed,
                    Timestamp.from(opNow),
                    participationId
            );

            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("surveyId", surveyId);
            meta.put("participationId", participationId);
            meta.put("attemptId", attemptId);
            meta.put("attemptRef", attemptRef);
            meta.put("attemptsUsed", nextUsed);
            meta.put("attemptsRemaining", allowedCodeAttempts - nextUsed);
            auditLogService.record(
                    "SURVEY_ATTEMPT_CODE_FAILED",
                    studentId,
                    studentId,
                    "Invalid completion code submitted on active attempt",
                    clientIp,
                    toJson(meta)
            );
            if (idempotencyKey != null) {
                jdbcTemplate.update(
                        """
                        INSERT INTO attempt_code_idempotency (
                            student_id, attempt_id, idempotency_key, request_fingerprint,
                            outcome, attempts_used, attempts_remaining, allowed_attempts, created_at
                        )
                        VALUES (?, ?, ?, ?, 'WRONG_CODE', ?, ?, ?, ?)
                        """,
                        studentId,
                        attemptId,
                        idempotencyKey,
                        requestFingerprint,
                        nextUsed,
                        allowedCodeAttempts - nextUsed,
                        allowedCodeAttempts,
                        Timestamp.from(opNow)
                );
            }
            return new WrongCode(nextUsed, allowedCodeAttempts - nextUsed, allowedCodeAttempts);
        }

        // Valid code path: compute authoritative server elapsed duration, route TOO_FAST to MANUAL_REVIEW
        long elapsedLong = Math.max(0L, Duration.between(startedAt, opNow).getSeconds());
        int elapsedSeconds = (int) Math.min(Integer.MAX_VALUE, elapsedLong);
        boolean tooFast = elapsedSeconds < minDurationSeconds;
        String submissionStatus = tooFast ? "MANUAL_REVIEW" : "PENDING";
        Instant autoApproveDueAt = tooFast ? null : opNow.plus(Duration.ofHours(AUTO_APPROVE_HOURS)).truncatedTo(ChronoUnit.MICROS);

        int submittedRows = jdbcTemplate.update(
                """
                UPDATE attempts
                SET state = ?,
                    ended_at = ?,
                    end_reason = 'SUBMITTED',
                    updated_at = ?
                WHERE id = ? AND state = ? AND expires_at > ?
                """,
                ParticipationPolicy.STATE_SUBMITTED,
                Timestamp.from(opNow),
                Timestamp.from(opNow),
                attemptId,
                ParticipationPolicy.STATE_STARTED,
                Timestamp.from(opNow)
        );
        if (submittedRows != 1) {
            return new ExpiredOnSubmit();
        }

        // Increment code_attempts_used strictly AFTER attempts CAS succeeds (m-01)
        int nextUsed = codeAttemptsUsed + 1;
        jdbcTemplate.update(
                "UPDATE participations SET code_attempts_used = ?, updated_at = ? WHERE id = ?",
                nextUsed,
                Timestamp.from(opNow),
                participationId
        );

        if (startJournalId == null) {
            throw new IllegalStateException("Cannot submit reserved attempt #" + attemptId + " with null start_journal_id");
        }
        // Pass hasMoreInFlightObligations = true because this submission itself remains pending/manual review
        long submitJournalId = walletService.moveAttemptReserveToStudentPending(
                survey.getCreatorId(),
                studentId,
                surveyId,
                approvalHoldId,
                reservedPriceVnd,
                reservedRewardVnd,
                reservedFeeVnd,
                attemptRef,
                survey.getTitle(),
                true
        );

        Long submissionId = jdbcTemplate.queryForObject(
                """
                INSERT INTO submissions (
                    survey_id, student_id, completion_code, duration_seconds, status,
                    submitted_at, reviewed_at,
                    participation_id, attempt_id, attempt_ref,
                    submit_idempotency_key, submit_request_fingerprint, submit_journal_id,
                    too_fast_flag, auto_approve_due_at,
                    reserved_price_vnd, reserved_reward_vnd, reserved_fee_vnd
                )
                VALUES (?, ?, '[VERIFIED]', ?, ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                surveyId,
                studentId,
                elapsedSeconds,
                submissionStatus,
                Timestamp.from(opNow),
                participationId,
                attemptId,
                attemptRef,
                idempotencyKey,
                requestFingerprint,
                submitJournalId,
                tooFast,
                autoApproveDueAt == null ? null : Timestamp.from(autoApproveDueAt),
                reservedPriceVnd,
                reservedRewardVnd,
                reservedFeeVnd
        );

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", surveyId);
        meta.put("participationId", participationId);
        meta.put("attemptId", attemptId);
        meta.put("attemptRef", attemptRef);
        meta.put("submissionId", submissionId);
        meta.put("submissionStatus", submissionStatus);
        meta.put("tooFastFlag", tooFast);
        meta.put("elapsedSeconds", elapsedSeconds);
        meta.put("minDurationSeconds", minDurationSeconds);
        meta.put("submitJournalId", submitJournalId);
        auditLogService.record(
                tooFast ? "SURVEY_SUBMISSION_MANUAL_REQUIRED" : "SURVEY_SUBMISSION_RECEIVED",
                studentId,
                studentId,
                tooFast
                        ? "Attempt submitted faster than 50% duration; routed to manual review"
                        : "Attempt submitted and moved to pending review (JP escrow posted)",
                clientIp,
                toJson(meta)
        );

        return new Submitted(loadSubmissionResponse(submissionId, survey.getTitle(), opNow));
    }

    private AttemptSubmissionResponse loadSubmissionResponse(long submissionId, String surveyTitle, Instant serverNow) {
        return jdbcTemplate.queryForObject(
                """
                SELECT sub.id, sub.attempt_id, sub.participation_id, sub.survey_id, sub.attempt_ref,
                       a.state AS attempt_state, sub.status AS submission_status,
                       sub.too_fast_flag, sub.duration_seconds, a.min_duration_seconds,
                       sub.reserved_reward_vnd, sub.submitted_at, sub.auto_approve_due_at,
                       p.code_attempts_used, p.allowed_code_attempts
                FROM submissions sub
                JOIN attempts a ON a.id = sub.attempt_id
                JOIN participations p ON p.id = sub.participation_id
                WHERE sub.id = ?
                """,
                (rs, rowNum) -> new AttemptSubmissionResponse(
                        rs.getLong("id"),
                        rs.getLong("attempt_id"),
                        rs.getLong("participation_id"),
                        rs.getLong("survey_id"),
                        surveyTitle,
                        rs.getString("attempt_ref"),
                        rs.getString("attempt_state"),
                        rs.getString("submission_status"),
                        rs.getBoolean("too_fast_flag"),
                        rs.getInt("duration_seconds"),
                        rs.getInt("min_duration_seconds"),
                        rs.getLong("reserved_reward_vnd"),
                        ParticipationPolicy.getInstant(rs, "submitted_at"),
                        ParticipationPolicy.getInstant(rs, "auto_approve_due_at"),
                        serverNow,
                        rs.getInt("code_attempts_used"),
                        rs.getInt("allowed_code_attempts"),
                        PricingEngine.RELEASE_MODE_SIMULATED
                ),
                submissionId
        );
    }

    private String computeHmacHex(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(hmacSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("HMAC-SHA256 unavailable for submission idempotency fingerprint", ex);
        }
    }

    private static boolean constantTimeEqualsIgnoreCase(String expected, String actualUpper) {
        byte[] expectedBytes = expected.toUpperCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        byte[] actualBytes = actualUpper.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedBytes, actualBytes);
    }

    private static boolean constantTimeEqualsHex(String expected, String actual) {
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8)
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

    private String toJson(Map<String, Object> data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize submission audit metadata", ex);
        }
    }
}
