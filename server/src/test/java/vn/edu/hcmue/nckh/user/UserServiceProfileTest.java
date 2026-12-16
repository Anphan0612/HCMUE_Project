package vn.edu.hcmue.nckh.user;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vn.edu.hcmue.nckh.auth.SessionService;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.dto.UpdateStudentProfileRequest;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServiceProfileTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private SessionService sessionService;

    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService(
                userRepository,
                new StudentEmailValidator("example.invalid"),
                sessionService
        );
    }

    @Test
    void getOrCreateStudentUser_DoesNotInferAcademicAttributesFromEmailLocalPart() {
        String rawEmail = "  49.01.104.056@EXAMPLE.INVALID ";
        String normalizedEmail = "49.01.104.056@example.invalid";

        User persisted = new User(normalizedEmail, "Nguyễn Văn A", null, null, null, null);
        persisted.setId(42L);

        when(userRepository.findByEmail(normalizedEmail))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(persisted));
        when(userRepository.insertStudentIfAbsent(normalizedEmail, "Nguyễn Văn A")).thenReturn(1);

        User result = userService.getOrCreateStudentUser(rawEmail, "  Nguyễn Văn A  ");

        verify(userRepository).insertStudentIfAbsent(normalizedEmail, "Nguyễn Văn A");
        assertThat(result.getId()).isEqualTo(42L);
        assertThat(result.getEmail()).isEqualTo(normalizedEmail);
        assertThat(result.getMssv()).isNull();
        assertThat(result.getBatch()).isNull();
        assertThat(result.getAcademicYear()).isNull();
        assertThat(result.getFacultyName()).isNull();
        assertThat(result.getMajorName()).isNull();
        assertThat(result.getAdvisorName()).isNull();
        assertThat(result.isProfileSelfDeclared()).isTrue();
    }

    @Test
    void updateSelfDeclaredProfile_TrimsFieldsNormalizesBlanksAndPreservesImmutableFields() {
        User principal = new User("sv@example.invalid", "Tên cũ", null, null, null, null);
        principal.setId(10L);
        principal.setRole("STUDENT");
        principal.setTrustLevel(1);
        principal.setAccountStatus("ACTIVE");

        when(userRepository.findById(10L)).thenReturn(Optional.of(principal));
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        UpdateStudentProfileRequest request = new UpdateStudentProfileRequest(
                "  Trần Thị B  ",
                "  50.01.901.001  ",
                "  Tâm lý học giáo dục  ",
                "   ",
                3,
                "  TS. Lê Văn C  "
        );

        User updated = userService.updateSelfDeclaredProfile(principal, request);

        assertThat(updated.getEmail()).isEqualTo("sv@example.invalid");
        assertThat(updated.getRole()).isEqualTo("STUDENT");
        assertThat(updated.getAccountStatus()).isEqualTo("ACTIVE");
        assertThat(updated.getTrustLevel()).isEqualTo(1);
        assertThat(updated.getFullName()).isEqualTo("Trần Thị B");
        assertThat(updated.getMssv()).isEqualTo("50.01.901.001");
        assertThat(updated.getMajorName()).isEqualTo("Tâm lý học giáo dục");
        assertThat(updated.getFacultyName()).isNull();
        assertThat(updated.getAcademicYear()).isEqualTo(3);
        assertThat(updated.getAdvisorName()).isEqualTo("TS. Lê Văn C");
        assertThat(updated.isProfileSelfDeclared()).isTrue();
    }

    @Test
    void updateSelfDeclaredProfile_RejectsLockedAccountAndNullPrincipal() {
        assertThatThrownBy(() -> userService.updateSelfDeclaredProfile(
                null,
                new UpdateStudentProfileRequest("Sinh viên A", null, null, null, null, null)
        ))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", "UNAUTHORIZED");

        User locked = new User("locked@example.invalid", "Locked", null, null, null, null);
        locked.setId(11L);
        locked.setAccountStatus("LOCKED");

        assertThatThrownBy(() -> userService.updateSelfDeclaredProfile(
                locked,
                new UpdateStudentProfileRequest("Sinh viên B", null, null, null, null, null)
        ))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", "ACCOUNT_LOCKED");
    }
}
