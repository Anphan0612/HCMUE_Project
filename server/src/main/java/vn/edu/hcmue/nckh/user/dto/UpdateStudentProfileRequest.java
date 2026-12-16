package vn.edu.hcmue.nckh.user.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateStudentProfileRequest(
        @NotBlank(message = "Họ và tên không được để trống")
        @Size(min = 2, max = 120, message = "Họ và tên phải từ 2 đến 120 ký tự")
        String fullName,

        @Size(max = 50, message = "Mã sinh viên tối đa 50 ký tự")
        String mssv,

        @Size(max = 255, message = "Ngành học tối đa 255 ký tự")
        String majorName,

        @Size(max = 255, message = "Tên khoa tối đa 255 ký tự")
        String facultyName,

        @Min(value = 1, message = "Năm học phải từ 1 đến 6")
        @Max(value = 6, message = "Năm học phải từ 1 đến 6")
        Integer academicYear,

        @Size(max = 255, message = "Tên giảng viên hướng dẫn tối đa 255 ký tự")
        String advisorName
) {}
