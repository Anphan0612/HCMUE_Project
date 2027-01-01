package vn.edu.hcmue.nckh.survey;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.hcmue.nckh.admin.AuditLogService;
import vn.edu.hcmue.nckh.wallet.WalletService;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Releases expired ATT_STARTED attempts and returns their reserved P VND from
 * attempt_reserved back to survey_free atomically (S4-01).
 *
 * Uses a dedicated bean so REQUIRES_NEW transactions proxy cleanly without self-invocation.
 * Canonical lock order: surveys (FOR UPDATE) -> attempts (FOR UPDATE) -> wallets -> wallet_holds.
 */
@Service
public class AttemptExpiryService {

    private static final Logger log = LoggerFactory.getLogger(AttemptExpiryService.class);
    private static final int DEFAULT_BATCH_LIMIT = 50;

    private final SurveyRepository surveyRepository;
    private final WalletService walletService;
    private final AuditLogService auditLogService;
    private final ParticipationPolicy policy;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTx;

    public AttemptExpiryService(
            SurveyRepository surveyRepository,
            WalletService walletService,
            AuditLogService auditLogService,
            ParticipationPolicy policy,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.surveyRepository = surveyRepository;
        this.walletService = walletService;
        this.auditLogService = auditLogService;
        this.policy = policy;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public int expireOverdueForStudent(long studentId) {
        List<Long> overdueIds = jdbcTemplate.queryForList(
                """
                SELECT id
                FROM attempts
                WHERE student_id = ?
                  AND state = ?
                  AND expires_at <= clock_timestamp()
                ORDER BY expires_at ASC, id ASC
                """,
                Long.class,
                studentId,
                ParticipationPolicy.STATE_STARTED
        );
        return expireByIds(overdueIds);
    }

    public int expireOverdueBatch(int limit) {
        int safeLimit = limit <= 0 ? DEFAULT_BATCH_LIMIT : Math.min(limit, 200);
        List<Long> overdueIds = jdbcTemplate.queryForList(
                """
                SELECT id
                FROM attempts
                WHERE state = ?
                  AND expires_at <= clock_timestamp()
                ORDER BY expires_at ASC, id ASC
                LIMIT ?
                """,
                Long.class,
                ParticipationPolicy.STATE_STARTED,
                safeLimit
        );
        return expireByIds(overdueIds);
    }

    /**
     * Inline expiry strictly for overdue attempts belonging to a survey whose row lock
     * is ALREADY held by the caller inside the current transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int expireOverdueForLockedSurvey(Survey survey, Instant opNow) {
        List<Map<String, Object>> lockedAttempts = jdbcTemplate.queryForList(
                """
                SELECT id, participation_id, student_id, sequence, attempt_ref,
                       reserved_price_vnd, start_journal_id, expires_at
                FROM attempts
                WHERE survey_id = ?
                  AND state = ?
                  AND expires_at <= ?
                ORDER BY id ASC
                FOR UPDATE SKIP LOCKED
                """,
                survey.getId(),
                ParticipationPolicy.STATE_STARTED,
                Timestamp.from(opNow)
        );
        int expired = 0;
        for (Map<String, Object> row : lockedAttempts) {
            finalizeExpiredAttempt(survey, row, opNow, "scheduler-inline");
            expired++;
        }
        return expired;
    }

    public boolean expireSingleAttempt(long attemptId) {
        Boolean expired = requiresNewTx.execute(status -> expireSingleAttemptInTx(attemptId));
        return Boolean.TRUE.equals(expired);
    }

    private boolean expireSingleAttemptInTx(long attemptId) {
        List<Long> surveyIds = jdbcTemplate.queryForList(
                "SELECT survey_id FROM attempts WHERE id = ? AND state = ?",
                Long.class,
                attemptId,
                ParticipationPolicy.STATE_STARTED
        );
        if (surveyIds.isEmpty()) {
            return false;
        }
        long surveyId = surveyIds.get(0);

        // Canonical lock order: surveys -> attempts -> wallets -> wallet_holds
        Survey survey = surveyRepository.findByIdForUpdate(surveyId).orElse(null);
        if (survey == null) {
            return false;
        }

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                SELECT id, participation_id, student_id, sequence, attempt_ref,
                       reserved_price_vnd, start_journal_id, expires_at
                FROM attempts
                WHERE id = ?
                  AND survey_id = ?
                  AND state = ?
                FOR UPDATE SKIP LOCKED
                """,
                attemptId,
                surveyId,
                ParticipationPolicy.STATE_STARTED
        );
        if (rows.isEmpty()) {
            return false;
        }

        Map<String, Object> row = rows.get(0);
        Instant opNow = policy.getDbNowMicros();
        Instant expiresAt = ((Timestamp) row.get("expires_at")).toInstant().truncatedTo(ChronoUnit.MICROS);
        if (expiresAt.isAfter(opNow)) {
            return false;
        }

        finalizeExpiredAttempt(survey, row, opNow, "ttl-expiry");
        return true;
    }

    private int expireByIds(List<Long> ids) {
        int expired = 0;
        for (Long id : ids) {
            try {
                if (expireSingleAttempt(id)) {
                    expired++;
                }
            } catch (Exception ex) {
                log.warn("Failed to expire overdue attempt #{}: {}", id, ex.getMessage());
            }
        }
        return expired;
    }

    private void finalizeExpiredAttempt(Survey survey, Map<String, Object> row, Instant opNow, String source) {
        long attemptId = ((Number) row.get("id")).longValue();
        long participationId = ((Number) row.get("participation_id")).longValue();
        long studentId = ((Number) row.get("student_id")).longValue();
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
                        "Cannot release reserved attempt #" + attemptId + ": survey #" + survey.getId() + " has null approval_hold_id"
                );
            }
            releaseJournalId = walletService.releaseAttemptBudget(
                    survey.getCreatorId(),
                    survey.getId(),
                    survey.getApprovalHoldId(),
                    reservedPriceVnd,
                    studentId,
                    attemptRef,
                    "TTL expired"
            );
        }

        int updated = jdbcTemplate.update(
                """
                UPDATE attempts
                SET state = ?,
                    ended_at = ?,
                    end_reason = 'TTL_EXPIRED',
                    release_journal_id = ?,
                    updated_at = ?
                WHERE id = ? AND state = ?
                """,
                ParticipationPolicy.STATE_EXPIRED,
                Timestamp.from(opNow),
                releaseJournalId,
                Timestamp.from(opNow),
                attemptId,
                ParticipationPolicy.STATE_STARTED
        );
        if (updated != 1) {
            throw new IllegalStateException("Expected attempt #" + attemptId + " to transition to ATT_EXPIRED");
        }

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("surveyId", survey.getId());
        meta.put("participationId", participationId);
        meta.put("attemptId", attemptId);
        meta.put("attemptRef", attemptRef);
        meta.put("sequence", sequence);
        meta.put("reservedPriceVnd", reservedPriceVnd);
        meta.put("releaseJournalId", releaseJournalId);
        meta.put("source", source);
        auditLogService.record(
                "SURVEY_ATTEMPT_EXPIRED",
                null,
                studentId,
                "Survey attempt expired after TTL; slot and budget released",
                "system",
                toJson(meta)
        );
    }

    private String toJson(Map<String, Object> data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize attempt expiry audit metadata", ex);
        }
    }
}
