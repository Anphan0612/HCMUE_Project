package vn.edu.hcmue.nckh.auth.dto;

public record AuthResponse(
        String token,
        Long userId,
        String email,
        String fullName,
        String mssv,
        Integer batch,
        Integer academicYear,
        String facultyName,
        String role,
        Integer trustLevel,
        String trustLevelDescription,
        String majorName,
        String advisorName,
        boolean profileSelfDeclared,
        boolean mfaVerified,
        boolean mfaEnrolled
) {}
