package vn.edu.hcmue.nckh.user;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.auth.SessionService;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.dto.UpdateStudentProfileRequest;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final StudentEmailValidator emailValidator;
    private final SessionService sessionService;

    public UserService(
            UserRepository userRepository,
            StudentEmailValidator emailValidator,
            SessionService sessionService
    ) {
        this.userRepository = userRepository;
        this.emailValidator = emailValidator;
        this.sessionService = sessionService;
    }

    public Optional<User> findByEmail(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        return userRepository.findByEmail(email.trim().toLowerCase(Locale.ROOT));
    }

    public User getById(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new BusinessException("Không tìm thấy người dùng", HttpStatus.NOT_FOUND, "USER_NOT_FOUND"));
    }

    /**
     * Atomically fetches or creates a student account using only normalized email.
     * Uses PostgreSQL ON CONFLICT DO NOTHING so concurrent requests never abort transactions,
     * and never infers MSSV/faculty/major/academicYear from email local-part.
     */
    @Transactional
    public User getOrCreateStudentUser(String rawEmail, String fullName) {
        String normalizedEmail = emailValidator.normalizeAndValidate(rawEmail);
        return userRepository.findByEmail(normalizedEmail).orElseGet(() -> {
            String trimmedName = trimToNull(fullName);
            String displayName = trimmedName != null ? trimmedName : "Sinh viên";
            userRepository.insertStudentIfAbsent(normalizedEmail, displayName);
            return userRepository.findByEmail(normalizedEmail)
                    .orElseThrow(() -> new IllegalStateException(
                            "Không thể khởi tạo hoặc truy xuất tài khoản sau upsert nguyên tử"));
        });
    }

    /**
     * Fetches the authenticated user's fresh profile from the database without trusting principal cache staleness.
     */
    @Transactional(readOnly = true)
    public User getAuthenticatedProfile(User currentUser) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        return getById(principal.getId());
    }

    /**
     * Updates only self-declared profile attributes for the authenticated user.
     * Email, role, trustLevel, and accountStatus are never mutable through this path.
     */
    @Transactional
    public User updateSelfDeclaredProfile(User currentUser, UpdateStudentProfileRequest request) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        User managed = getById(principal.getId());
        String normalizedName = trimToNull(request.fullName());
        if (normalizedName == null || normalizedName.length() < 2) {
            throw new BusinessException(
                    "Họ và tên phải có ít nhất 2 ký tự",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }

        managed.setFullName(normalizedName);
        managed.setMssv(trimToNull(request.mssv()));
        managed.setMajorName(trimToNull(request.majorName()));
        managed.setFacultyName(trimToNull(request.facultyName()));
        managed.setAcademicYear(request.academicYear());
        managed.setAdvisorName(trimToNull(request.advisorName()));
        managed.setProfileSelfDeclared(true);
        managed.setUpdatedAt(Instant.now());
        return userRepository.saveAndFlush(managed);
    }

    /**
     * Locks an account and immediately revokes all active server-side sessions in the same transaction.
     */
    @Transactional
    public User lockAccount(Long userId, String reason) {
        User user = getById(userId);
        user.setAccountStatus("LOCKED");
        user.setLockedAt(Instant.now());
        user.setLockReason(trimToNull(reason));
        user.setUpdatedAt(Instant.now());
        User saved = userRepository.saveAndFlush(user);
        sessionService.revokeAllForUser(userId, SessionService.REVOKE_REASON_ACCOUNT_LOCKED);
        return saved;
    }

    @Transactional
    public User unlockAccount(Long userId) {
        User user = getById(userId);
        user.setAccountStatus("ACTIVE");
        user.setLockedAt(null);
        user.setLockReason(null);
        user.setUpdatedAt(Instant.now());
        return userRepository.saveAndFlush(user);
    }

    @Transactional
    public User updateTrustLevel(Long userId, int level) {
        User user = getById(userId);
        user.setTrustLevel(level);
        return userRepository.save(user);
    }

    static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
