package vn.edu.hcmue.nckh.user;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import static org.junit.jupiter.api.Assertions.*;

class StudentEmailParserTest {

    private StudentEmailParser parser;

    @BeforeEach
    void setUp() {
        parser = new StudentEmailParser();
    }

    @Test
    void parse_ValidEmailWithDots_Success() {
        StudentEmailParser.ParsedStudentInfo info = parser.parse("49.01.104.056@student.hcmue.edu.vn");
        assertTrue(info.isOfficialStudentFormat());
        assertEquals("49.01.104.056", info.mssv());
        assertEquals(49, info.batch());
        assertEquals(3, info.academicYear());
        assertTrue(info.facultyName().contains("Khoa học Giáo dục"));
    }

    @Test
    void parse_ValidEmailWithoutDots_Success() {
        StudentEmailParser.ParsedStudentInfo info = parser.parse("4801104012@student.hcmue.edu.vn");
        assertTrue(info.isOfficialStudentFormat());
        assertEquals("48.01.104.012", info.mssv());
        assertEquals(48, info.batch());
        assertEquals(4, info.academicYear());
    }

    @Test
    void parse_FacultyEmail_ThrowsException() {
        BusinessException ex = assertThrows(BusinessException.class, () -> parser.parse("annt@hcmue.edu.vn"));
        assertEquals("FACULTY_EMAIL_NOT_ALLOWED", ex.getErrorCode());
    }

    @Test
    void parse_ExternalEmail_ThrowsException() {
        BusinessException ex = assertThrows(BusinessException.class, () -> parser.parse("someone@gmail.com"));
        assertEquals("DOMAIN_NOT_ALLOWED", ex.getErrorCode());
    }
}
