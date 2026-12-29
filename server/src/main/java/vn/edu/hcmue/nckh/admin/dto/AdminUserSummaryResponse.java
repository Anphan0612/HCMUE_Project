package vn.edu.hcmue.nckh.admin.dto;

import java.time.Instant;

public record AdminUserSummaryResponse(
        Long id,
        String email,
        String fullName,
        String role,
        String accountStatus,
        String mssv,
        String facultyName,
        String majorName,
        Integer academicYear,
        Instant lockedAt,
        String lockReason,
        Instant createdAt,
        Instant updatedAt
) {}
