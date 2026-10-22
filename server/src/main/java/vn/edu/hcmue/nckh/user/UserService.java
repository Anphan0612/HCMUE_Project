package vn.edu.hcmue.nckh.user;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.util.Optional;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final StudentEmailParser emailParser;

    public UserService(UserRepository userRepository, StudentEmailParser emailParser) {
        this.userRepository = userRepository;
        this.emailParser = emailParser;
    }

    public Optional<User> findByEmail(String email) {
        return userRepository.findByEmail(email);
    }

    public User getById(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new BusinessException("Không tìm thấy người dùng", org.springframework.http.HttpStatus.NOT_FOUND, "USER_NOT_FOUND"));
    }

    @Transactional
    public User getOrCreateStudentUser(String email, String fullName) {
        return userRepository.findByEmail(email).orElseGet(() -> {
            StudentEmailParser.ParsedStudentInfo info = emailParser.parse(email);
            String name = (fullName != null && !fullName.isBlank()) ? fullName : "Sinh viên " + info.mssv();
            User newUser = new User(
                    email,
                    name,
                    info.mssv(),
                    info.batch(),
                    info.academicYear(),
                    info.facultyName()
            );
            return userRepository.save(newUser);
        });
    }

    @Transactional
    public User updateTrustLevel(Long userId, int level) {
        User user = getById(userId);
        user.setTrustLevel(level);
        return userRepository.save(user);
    }
}
