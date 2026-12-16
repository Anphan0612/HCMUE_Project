package vn.edu.hcmue.nckh.user.dto;

import vn.edu.hcmue.nckh.user.User;

import java.time.Instant;

public record StudentProfileResponse(
        Long userId,
        String email,
        String fullName,
        String mssv,
        String majorName,
        String facultyName,
        Integer academicYear,
        String advisorName,
        boolean profileSelfDeclared,
        String identityNote,
        Instant updatedAt
) {
    public static final String SELF_DECLARED_IDENTITY_NOTE =
            "Thông tin hồ sơ do sinh viên tự khai, không phải xác nhận tình trạng đang học hay ngành học từ HCMUE.";

    public static StudentProfileResponse from(User user) {
        return new StudentProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getMssv(),
                user.getMajorName(),
                user.getFacultyName(),
                user.getAcademicYear(),
                user.getAdvisorName(),
                user.isProfileSelfDeclared(),
                SELF_DECLARED_IDENTITY_NOTE,
                user.getUpdatedAt()
        );
    }
}
