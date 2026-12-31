package vn.edu.hcmue.nckh.survey;

import java.util.List;

/**
 * Deterministic evaluation of whether an authenticated student can participate in a survey,
 * based on survey lifecycle state, slot capacity, deadline, ownership, and self-declared profile.
 */
public record SurveyEligibilityResult(
        int remainingSlots,
        boolean deadlinePassed,
        boolean ownSurvey,
        boolean eligibleByProfile,
        List<String> eligibilityReasons,
        boolean acceptingParticipation,
        String participationBlockReason
) {
    public SurveyEligibilityResult {
        eligibilityReasons = eligibilityReasons == null ? List.of() : List.copyOf(eligibilityReasons);
    }
}
