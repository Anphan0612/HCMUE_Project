package vn.edu.hcmue.nckh.admin;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.admin.dto.AuditLogResponse;
import vn.edu.hcmue.nckh.admin.dto.PagedResponse;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

/**
 * Append-only security & account-lock audit log service.
 * Never store passwords, TOTP secrets, OTP/TOTP codes, or recovery codes in reason/metadataJson.
 */
@Service
public class AuditLogService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_REASON_LENGTH = 500;
    private static final int MAX_IP_LENGTH = 64;

    private final JdbcTemplate jdbcTemplate;

    public AuditLogService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public void record(
            String action,
            Long actorUserId,
            Long targetUserId,
            String reason,
            String clientIp,
            String metadataJson
    ) {
        insertRow(action, actorUserId, targetUserId, reason, clientIp, metadataJson);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDetached(
            String action,
            Long actorUserId,
            Long targetUserId,
            String reason,
            String clientIp,
            String metadataJson
    ) {
        insertRow(action, actorUserId, targetUserId, reason, clientIp, metadataJson);
    }

    private void insertRow(
            String action,
            Long actorUserId,
            Long targetUserId,
            String reason,
            String clientIp,
            String metadataJson
    ) {
        jdbcTemplate.update(
                """
                INSERT INTO audit_logs (action, actor_user_id, target_user_id, reason, client_ip, metadata_json, created_at)
                VALUES (?, ?, ?, ?, ?, ?, clock_timestamp())
                """,
                action,
                actorUserId,
                targetUserId,
                truncate(reason, MAX_REASON_LENGTH),
                truncate(clientIp, MAX_IP_LENGTH),
                metadataJson
        );
    }

    @Transactional(readOnly = true)
    public PagedResponse<AuditLogResponse> listAuditLogs(int page, int size, Long targetUserId, String action) {
        int safePage = Math.max(0, Math.min(page, 100_000));
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        long offset = (long) safePage * safeSize;

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (targetUserId != null) {
            where.append(" AND a.target_user_id = ?");
            params.add(targetUserId);
        }
        if (action != null && !action.isBlank()) {
            where.append(" AND a.action = ?");
            params.add(action.trim());
        }

        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs a" + where,
                Long.class,
                params.toArray()
        );
        long totalElements = total == null ? 0L : total;

        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(safeSize);
        dataParams.add(offset);

        List<AuditLogResponse> items = jdbcTemplate.query(
                """
                SELECT a.id,
                       a.action,
                       a.actor_user_id,
                       actor.email AS actor_email,
                       a.target_user_id,
                       target.email AS target_email,
                       a.reason,
                       a.client_ip,
                       a.metadata_json,
                       a.created_at
                FROM audit_logs a
                LEFT JOIN users actor ON actor.id = a.actor_user_id
                LEFT JOIN users target ON target.id = a.target_user_id
                """ + where + " ORDER BY a.created_at DESC, a.id DESC LIMIT ? OFFSET ?",
                (rs, rowNum) -> {
                    Timestamp createdAt = rs.getTimestamp("created_at");
                    long actorIdVal = rs.getLong("actor_user_id");
                    Long actorId = rs.wasNull() ? null : actorIdVal;
                    long targetIdVal = rs.getLong("target_user_id");
                    Long targetId = rs.wasNull() ? null : targetIdVal;
                    return new AuditLogResponse(
                            rs.getLong("id"),
                            rs.getString("action"),
                            actorId,
                            rs.getString("actor_email"),
                            targetId,
                            rs.getString("target_email"),
                            rs.getString("reason"),
                            rs.getString("client_ip"),
                            rs.getString("metadata_json"),
                            createdAt == null ? null : createdAt.toInstant()
                    );
                },
                dataParams.toArray()
        );

        int totalPages = safeSize == 0 ? 0 : (int) Math.ceil((double) totalElements / safeSize);
        return new PagedResponse<>(items, safePage, safeSize, totalElements, totalPages);
    }

    private static String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
