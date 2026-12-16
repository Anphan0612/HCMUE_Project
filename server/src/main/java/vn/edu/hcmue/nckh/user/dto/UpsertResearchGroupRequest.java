package vn.edu.hcmue.nckh.user.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpsertResearchGroupRequest(
        @NotBlank(message = "Tên nhóm nghiên cứu không được để trống")
        @Size(min = 2, max = 200, message = "Tên nhóm nghiên cứu phải từ 2 đến 200 ký tự")
        String name,

        @Size(max = 255, message = "Ngành học tối đa 255 ký tự")
        String majorName,

        @Min(value = 1, message = "Năm học phải từ 1 đến 6")
        @Max(value = 6, message = "Năm học phải từ 1 đến 6")
        Integer academicYear,

        @Size(max = 255, message = "Tên giảng viên hướng dẫn tối đa 255 ký tự")
        String advisorName,

        @Size(max = 1000, message = "Mô tả nhóm tối đa 1000 ký tự")
        String description
) {}
