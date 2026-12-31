package vn.edu.hcmue.nckh.survey.dto;

import jakarta.validation.constraints.NotNull;

/**
 * Explicit quote confirmation payload required to move a survey from DRAFT to PENDING_APPROVAL.
 */
public record SubmitSurveyForApprovalRequest(
        @NotNull(message = "Thiếu phiên bản bảng giá đã xác nhận")
        Integer confirmedPricingConfigVersion,

        @NotNull(message = "Thiếu tổng số tiền cần tạm giữ đã xác nhận")
        Long confirmedTotalBudgetVnd,

        @NotNull(message = "Vui lòng xác nhận thông tin nghiên cứu và số tiền cần tạm giữ")
        Boolean consentDisclaimerConfirmed
) {}
