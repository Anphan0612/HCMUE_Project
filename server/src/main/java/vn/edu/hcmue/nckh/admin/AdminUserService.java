package vn.edu.hcmue.nckh.admin;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.admin.dto.AdminUserSummaryResponse;
import vn.edu.hcmue.nckh.admin.dto.PagedResponse;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserService;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Admin user management & account lock/unlock service with mandatory audit trail.
 * Always delegates session revocation atomically to UserService.lockAccount(...).
 */
@Service
public class AdminUserService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_SEARCH_LENGTH = 200;

    private final JdbcTemplate jdbcTemplate;
    private final UserService userService;
    private final AuditLogService auditLogService;

    public AdminUserService(
            JdbcTemplate jdbcTemplate,
            UserService userService,
            AuditLogService auditLogService
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.userService = userService;
        this.auditLogService = auditLogService;
    }

    @Transactional(readOnly = true)
    public PagedResponse<AdminUserSummaryResponse> listUsers(
            int page,
            int size,
            String search,
            String role,
            String status
    ) {
        int safePage = Math.max(0, Math.min(page, 100_000));
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        long offset = (long) safePage * safeSize;

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();

        if (search != null && !search.isBlank()) {
            String trimmedSearch = search.trim();
            if (trimmedSearch.length() > MAX_SEARCH_LENGTH) {
                trimmedSearch = trimmedSearch.substring(0, MAX_SEARCH_LENGTH);
            }
            String escaped = escapeLike(trimmedSearch.toLowerCase(Locale.ROOT));
            String pattern = "%" + escaped + "%";
            where.append(" AND (LOWER(email) LIKE ? ESCAPE '\\' OR LOWER(full_name) LIKE ? ESCAPE '\\' OR LOWER(COALESCE(mssv, '')) LIKE ? ESCAPE '\\')");
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        if (role != null && !role.isBlank()) {
            where.append(" AND UPPER(role) = ?");
            params.add(role.trim().toUpperCase(Locale.ROOT));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND UPPER(account_status) = ?");
            params.add(status.trim().toUpperCase(Locale.ROOT));
        }

        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users" + where,
                Long.class,
                params.toArray()
        );
        long totalElements = total == null ? 0L : total;

        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(safeSize);
        dataParams.add(offset);

        List<AdminUserSummaryResponse> items = jdbcTemplate.query(
                """
                SELECT id, email, full_name, role, account_status, mssv,
                       faculty_name, major_name, academic_year,
                       locked_at, lock_reason, created_at, updated_at
                FROM users
                """ + where + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, rowNum) -> {
                    int yearVal = rs.getInt("academic_year");
                    Integer academicYear = rs.wasNull() ? null : yearVal;
                    Timestamp lockedAt = rs.getTimestamp("locked_at");
                    Timestamp createdAt = rs.getTimestamp("created_at");
                    Timestamp updatedAt = rs.getTimestamp("updated_at");
                    return new AdminUserSummaryResponse(
                            rs.getLong("id"),
                            rs.getString("email"),
                            rs.getString("full_name"),
                            rs.getString("role"),
                            rs.getString("account_status"),
                            rs.getString("mssv"),
                            rs.getString("faculty_name"),
                            rs.getString("major_name"),
                            academicYear,
                            lockedAt == null ? null : lockedAt.toInstant(),
                            rs.getString("lock_reason"),
                            createdAt == null ? null : createdAt.toInstant(),
                            updatedAt == null ? null : updatedAt.toInstant()
                    );
                },
                dataParams.toArray()
        );

        int totalPages = safeSize == 0 ? 0 : (int) Math.ceil((double) totalElements / safeSize);
        return new PagedResponse<>(items, safePage, safeSize, totalElements, totalPages);
    }

    @Transactional
    public AdminUserSummaryResponse lockUser(User currentUser, Long targetUserId, String reason, String clientIp) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        String trimmedReason = requireReason(reason);

        if (admin.getId().equals(targetUserId)) {
            throw new BusinessException(
                    "Quản trị viên không thể tự khóa tài khoản của chính mình.",
                    HttpStatus.BAD_REQUEST,
                    "CANNOT_LOCK_SELF"
            );
        }

        User target = userService.getById(targetUserId);
        if ("ADMIN".equalsIgnoreCase(target.getRole())) {
            throw new BusinessException(
                    "Không thể khóa tài khoản quản trị viên khác qua API này.",
                    HttpStatus.FORBIDDEN,
                    "CANNOT_LOCK_ADMIN"
            );
        }

        User locked = userService.lockAccount(targetUserId, trimmedReason);
        auditLogService.record("ACCOUNT_LOCKED", admin.getId(), locked.getId(), trimmedReason, clientIp, null);
        return toSummary(locked);
    }

    @Transactional
    public AdminUserSummaryResponse unlockUser(User currentUser, Long targetUserId, String reason, String clientIp) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        String trimmedReason = requireReason(reason);

        User unlocked = userService.unlockAccount(targetUserId);
        auditLogService.record("ACCOUNT_UNLOCKED", admin.getId(), unlocked.getId(), trimmedReason, clientIp, null);
        return toSummary(unlocked);
    }

    private static String escapeLike(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < 3 || trimmed.length() > 500) {
            throw new BusinessException(
                    "Lý do phải từ 3 đến 500 ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        return trimmed;
    }

    private static AdminUserSummaryResponse toSummary(User user) {
        return new AdminUserSummaryResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.getAccountStatus(),
                user.getMssv(),
                user.getFacultyName(),
                user.getMajorName(),
                user.getAcademicYear(),
                user.getLockedAt(),
                user.getLockReason(),
                user.getCreatedAt(),
                user.getUpdatedAt()
        );
    }
}
