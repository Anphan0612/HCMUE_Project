package vn.edu.hcmue.nckh.user;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.util.Locale;
import java.util.Optional;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final StudentEmailValidator emailValidator;

    public UserService(UserRepository userRepository, StudentEmailValidator emailValidator) {
        this.userRepository = userRepository;
        this.emailValidator = emailValidator;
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
     * Fetches or creates a student account using only normalized email.
     * Per ADR-001 §3, MSSV/faculty/batch/academicYear are never inferred from email local-part.
     */
    @Transactional
    public User getOrCreateStudentUser(String rawEmail, String fullName) {
        String normalizedEmail = emailValidator.normalizeAndValidate(rawEmail);
        return userRepository.findByEmail(normalizedEmail).orElseGet(() -> {
            String displayName = (fullName != null && !fullName.isBlank())
                    ? fullName.trim()
                    : "Sinh viên";
            User newUser = new User(
                    normalizedEmail,
                    displayName,
                    null,
                    null,
                    null,
                    null
            );
            try {
                return userRepository.saveAndFlush(newUser);
            } catch (DataIntegrityViolationException ex) {
                return userRepository.findByEmail(normalizedEmail)
                        .orElseThrow(() -> ex);
            }
        });
    }

    @Transactional
    public User updateTrustLevel(Long userId, int level) {
        User user = getById(userId);
        user.setTrustLevel(level);
        return userRepository.save(user);
    }
}
