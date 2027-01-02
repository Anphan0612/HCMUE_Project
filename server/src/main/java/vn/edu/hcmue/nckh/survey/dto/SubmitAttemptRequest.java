package vn.edu.hcmue.nckh.survey.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Strict request body for submitting an external-form completion code on a reserved attempt (S4-02).
 * Captures unknown JSON fields via @JsonAnySetter so disallowed fields are rejected cleanly.
 */
public class SubmitAttemptRequest {

    private static final int MAX_UNKNOWN_FIELDS = 10;

    private String completionCode;
    private String idempotencyKey;
    private final List<String> unknownFields = new ArrayList<>();

    public SubmitAttemptRequest() {}

    public SubmitAttemptRequest(String completionCode, String idempotencyKey) {
        this.completionCode = completionCode;
        this.idempotencyKey = idempotencyKey;
    }

    public String completionCode() {
        return completionCode;
    }

    public String getCompletionCode() {
        return completionCode;
    }

    public void setCompletionCode(String completionCode) {
        this.completionCode = completionCode;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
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
