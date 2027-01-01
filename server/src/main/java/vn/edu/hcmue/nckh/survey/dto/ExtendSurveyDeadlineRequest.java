package vn.edu.hcmue.nckh.survey.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Strict request body for extending an ACTIVE/PAUSED survey deadline without changing
 * pricing snapshot, targetResponses, or held budget (J0).
 * Captures unknown JSON fields explicitly via @JsonAnySetter so rejection works even when
 * Spring Boot sets DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES to false.
 */
public class ExtendSurveyDeadlineRequest {

    private static final int MAX_UNKNOWN_FIELDS = 10;

    @NotNull(message = "Vui lòng chọn hạn chót mới.")
    private Instant newDeadlineAt;

    private String reason;

    private final List<String> unknownFields = new ArrayList<>();

    public ExtendSurveyDeadlineRequest() {}

    public ExtendSurveyDeadlineRequest(Instant newDeadlineAt, String reason) {
        this.newDeadlineAt = newDeadlineAt;
        this.reason = reason;
    }

    public Instant newDeadlineAt() {
        return newDeadlineAt;
    }

    public Instant getNewDeadlineAt() {
        return newDeadlineAt;
    }

    public void setNewDeadlineAt(Instant newDeadlineAt) {
        this.newDeadlineAt = newDeadlineAt;
    }

    public String reason() {
        return reason;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    @JsonAnySetter
    public void recordUnknownField(String name, Object ignored) {
        if (unknownFields.size() < MAX_UNKNOWN_FIELDS && name != null) {
            unknownFields.add(name);
        }
    }

    public List<String> unknownFields() {
        return Collections.unmodifiableList(unknownFields);
    }
}
