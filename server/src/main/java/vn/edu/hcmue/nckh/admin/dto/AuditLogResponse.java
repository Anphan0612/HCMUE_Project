package vn.edu.hcmue.nckh.admin.dto;

import java.time.Instant;

public record AuditLogResponse(
        Long id,
        String action,
        Long actorUserId,
        String actorEmail,
        Long targetUserId,
        String targetEmail,
        String reason,
        String clientIp,
        String metadataJson,
        Instant createdAt
) {}
