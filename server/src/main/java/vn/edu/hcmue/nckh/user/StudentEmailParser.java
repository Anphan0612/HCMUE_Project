package vn.edu.hcmue.nckh.user;

import org.springframework.stereotype.Component;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class StudentEmailParser {

    private static final Pattern STUDENT_MSSV_PATTERN = Pattern.compile("^(\\d{2})\\.?(\\d{2})\\.?(\\d{3})\\.?(\\d{3,4})$");

    private static final Map<String, String> MAJOR_MAPPING = Map.ofEntries(
            Map.entry("101", "Khoa Toán - Tin học (Sư phạm Toán)"),
            Map.entry("102", "Khoa Toán - Tin học (Sư phạm Tin)"),
            Map.entry("104", "Khoa Khoa học Giáo dục (GD học / Tâm lý học)"),
            Map.entry("107", "Khoa Vật lý (Sư phạm Vật lý)"),
            Map.entry("108", "Khoa Hóa học (Sư phạm Hóa học)"),
            Map.entry("109", "Khoa Sinh học (Sư phạm Sinh học)"),
            Map.entry("111", "Khoa Ngữ văn (Sư phạm Ngữ văn)"),
            Map.entry("115", "Khoa Tiếng Anh (Sư phạm Tiếng Anh)"),
            Map.entry("201", "Khoa Giáo dục Mầm non"),
            Map.entry("202", "Khoa Giáo dục Tiểu học"),
            Map.entry("203", "Khoa Giáo dục Đặc biệt")
    );

    public record ParsedStudentInfo(
            String rawEmail,
            String mssv,
            int batch,
            int academicYear,
            int enrollmentYear,
            String facultyName,
            boolean isOfficialStudentFormat
    ) {}

    public ParsedStudentInfo parse(String email) {
        if (email == null || email.isBlank()) {
            throw new BusinessException("Email không được để trống", org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_EMAIL");
        }

        String clean = email.trim().toLowerCase();

        if (clean.endsWith("@hcmue.edu.vn") && !clean.endsWith("@student.hcmue.edu.vn")) {
            throw new BusinessException("Tài khoản cán bộ/giảng viên (@hcmue.edu.vn) không được làm khảo sát sinh viên", 
                    org.springframework.http.HttpStatus.FORBIDDEN, "FACULTY_EMAIL_NOT_ALLOWED");
        }

        if (!clean.endsWith("@student.hcmue.edu.vn")) {
            throw new BusinessException("Email phải có đuôi @student.hcmue.edu.vn của trường ĐH Sư phạm TP.HCM", 
                    org.springframework.http.HttpStatus.BAD_REQUEST, "DOMAIN_NOT_ALLOWED");
        }

        String localPart = clean.replace("@student.hcmue.edu.vn", "");
        Matcher matcher = STUDENT_MSSV_PATTERN.matcher(localPart);

        if (!matcher.matches()) {
            throw new BusinessException("Cú pháp mã số sinh viên không hợp lệ. Chuẩn: [Khóa].[Hệ].[Mã ngành].[STT]", 
                    org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_MSSV_FORMAT");
        }

        String batchStr = matcher.group(1);
        String programStr = matcher.group(2);
        String majorStr = matcher.group(3);
        String sttStr = matcher.group(4);

        int batch = Integer.parseInt(batchStr);
        int enrollmentYear = 1974 + batch;

        // Giả định niên khóa khảo sát tham chiếu năm 2026
        int referenceYear = 2026;
        int academicYear = referenceYear - enrollmentYear;
        if (academicYear < 1) academicYear = 1;
        if (academicYear > 5) academicYear = 5;

        String facultyName = MAJOR_MAPPING.getOrDefault(majorStr, "Khoa chuyên môn (Mã ngành " + majorStr + ")");
        String standardMssv = String.format("%s.%s.%s.%s", batchStr, programStr, majorStr, sttStr);

        return new ParsedStudentInfo(
                email,
                standardMssv,
                batch,
                academicYear,
                enrollmentYear,
                facultyName,
                true
        );
    }
}
