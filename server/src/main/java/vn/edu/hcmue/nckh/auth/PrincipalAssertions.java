package vn.edu.hcmue.nckh.auth;

import org.springframework.http.HttpStatus;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.User;

/**
 * Principal-first ownership assertions (Zero IDOR guardrail per AGENTS.md §3).
 */
public final class PrincipalAssertions {

    private PrincipalAssertions() {}

    public static User requireAuthenticated(User currentUser) {
        if (currentUser == null || currentUser.getId() == null) {
            throw new BusinessException("Chưa đăng nhập", HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
        }
        if (!currentUser.isAccountActive()) {
            throw new BusinessException(
                    "Tài khoản hiện đang tạm khóa. Vui lòng liên hệ quản trị viên.",
                    HttpStatus.FORBIDDEN,
                    "ACCOUNT_LOCKED"
            );
        }
        return currentUser;
    }

    public static void requireSameUser(User currentUser, Long targetUserId) {
        User principal = requireAuthenticated(currentUser);
        if (targetUserId == null || !principal.getId().equals(targetUserId)) {
            throw new BusinessException(
                    "Bạn không có quyền thao tác trên dữ liệu của tài khoản khác.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }
    }

    public static User requireAdmin(User currentUser) {
        User principal = requireAuthenticated(currentUser);
        if (!"ADMIN".equalsIgnoreCase(principal.getRole())) {
            throw new BusinessException(
                    "Chức năng này chỉ dành cho quản trị viên.",
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED"
            );
        }
        return principal;
    }
}
