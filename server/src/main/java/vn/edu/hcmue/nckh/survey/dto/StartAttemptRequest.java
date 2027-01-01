package vn.edu.hcmue.nckh.survey.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Strict request body for starting a survey attempt (S4-01).
 * Captures unknown JSON keys via @JsonAnySetter so Spring Boot's default
 * FAIL_ON_UNKNOWN_PROPERTIES=false cannot silently swallow disallowed fields.
 */
public class StartAttemptRequest {

    private static final int MAX_UNKNOWN_FIELDS = 10;

    private String idempotencyKey;
    private final List<String> unknownFields = new ArrayList<>();

    public StartAttemptRequest() {}

    public StartAttemptRequest(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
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
