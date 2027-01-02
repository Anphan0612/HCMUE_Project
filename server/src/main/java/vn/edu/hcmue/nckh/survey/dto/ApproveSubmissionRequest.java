package vn.edu.hcmue.nckh.survey.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Strict request body for approving a pending or manual-review submission (S4-03).
 */
public final class ApproveSubmissionRequest {

    private String reviewNote;
    private String idempotencyKey;
    private final List<String> unknownFields = new ArrayList<>();

    public ApproveSubmissionRequest() {
    }

    public ApproveSubmissionRequest(String reviewNote, String idempotencyKey) {
        this.reviewNote = reviewNote;
        this.idempotencyKey = idempotencyKey;
    }

    public String reviewNote() {
        return reviewNote;
    }

    public void setReviewNote(String reviewNote) {
        this.reviewNote = reviewNote;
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
