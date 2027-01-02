package vn.edu.hcmue.nckh.survey.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Strict request body for rejecting a submission with structured reason code and explanation (S4-03).
 */
public final class RejectSubmissionRequest {

    private String reasonCode;
    private String reason;
    private String idempotencyKey;
    private final List<String> unknownFields = new ArrayList<>();

    public RejectSubmissionRequest() {
    }

    public RejectSubmissionRequest(String reasonCode, String reason, String idempotencyKey) {
        this.reasonCode = reasonCode;
        this.reason = reason;
        this.idempotencyKey = idempotencyKey;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public void setReasonCode(String reasonCode) {
        this.reasonCode = reasonCode;
    }

    public String reason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    @JsonAnySetter
    public void onUnknownField(String name, Object value) {
        unknownFields.add(name);
    }

    public List<String> unknownFields() {
        return Collections.unmodifiableList(unknownFields);
    }
}
