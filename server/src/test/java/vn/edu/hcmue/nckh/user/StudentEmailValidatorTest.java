package vn.edu.hcmue.nckh.user;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import static org.junit.jupiter.api.Assertions.*;

class StudentEmailValidatorTest {

    private StudentEmailValidator validator;

    @BeforeEach
    void setUp() {
        validator = new StudentEmailValidator("student.hcmue.edu.vn");
    }

    @Test
    void normalizeAndValidate_ValidStudentDomain_NormalizesWithoutRequiringMssvPattern() {
        assertEquals(
                "49.01.104.056@student.hcmue.edu.vn",
                validator.normalizeAndValidate("  49.01.104.056@STUDENT.HCMUE.EDU.VN ")
        );
        assertEquals(
                "sv.khgd+test@student.hcmue.edu.vn",
                validator.normalizeAndValidate("SV.KHGD+test@student.hcmue.edu.vn")
        );
    }

    @Test
    void normalizeAndValidate_FacultyDomain_RejectedWithForbidden() {
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> validator.normalizeAndValidate("giangvien@hcmue.edu.vn")
        );
        assertEquals("FACULTY_EMAIL_NOT_ALLOWED", ex.getErrorCode());
    }

    @Test
    void normalizeAndValidate_ExternalOrSubdomain_Rejected() {
        for (String invalid : new String[]{
                "student@gmail.com",
                "student@sub.student.hcmue.edu.vn",
                "student@evil-student.hcmue.edu.vn",
                "student@student.hcmue.edu.vn.evil.com"
        }) {
            BusinessException ex = assertThrows(
                    BusinessException.class,
                    () -> validator.normalizeAndValidate(invalid),
                    invalid
            );
            assertEquals("DOMAIN_NOT_ALLOWED", ex.getErrorCode(), invalid);
        }
    }

    @Test
    void normalizeAndValidate_HeaderInjectionOrMalformed_Rejected() {
        for (String malformed : new String[]{
                "",
                "   ",
                "a@b@student.hcmue.edu.vn",
                "Name <sv@student.hcmue.edu.vn>",
                "sv@student.hcmue.edu.vn\r\nBcc: victim@example.invalid",
                ".sv@student.hcmue.edu.vn",
                "sv..1@student.hcmue.edu.vn",
                "\u00A0sv@student.hcmue.edu.vn",
                "sv\u200B@student.hcmue.edu.vn",
                "\uFEFFsv@student.hcmue.edu.vn",
                "sv\uFF20student.hcmue.edu.vn"
        }) {
            BusinessException ex = assertThrows(
                    BusinessException.class,
                    () -> validator.normalizeAndValidate(malformed),
                    malformed
            );
            assertEquals("INVALID_EMAIL", ex.getErrorCode(), malformed);
        }
    }

    @Test
    void normalizeAndValidate_CustomTestDomain_AllowsExampleInvalidOnly() {
        StudentEmailValidator testValidator = new StudentEmailValidator("example.invalid");
        assertEquals("alice@example.invalid", testValidator.normalizeAndValidate("Alice@EXAMPLE.INVALID"));
        assertThrows(BusinessException.class, () -> testValidator.normalizeAndValidate("alice@student.hcmue.edu.vn"));
    }
}
