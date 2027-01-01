package vn.edu.hcmue.nckh.survey.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/**
 * Strict request body for extending an ACTIVE/PAUSED survey deadline without changing
 * pricing snapshot, targetResponses, or held budget (J0).
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record ExtendSurveyDeadlineRequest(
        @NotNull(message = "Vui lòng chọn hạn chót mới.")
        Instant newDeadlineAt,
        String reason
) {}
