package vn.edu.hcmue.nckh.survey.dto;

import vn.edu.hcmue.nckh.admin.dto.PagedResponse;

public record CreatorDashboardResponse(
        CreatorDashboardSummaryResponse summary,
        PagedResponse<CreatorSurveyDashboardItemResponse> surveys
) {}
