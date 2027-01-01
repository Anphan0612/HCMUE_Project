package vn.edu.hcmue.nckh.survey;

import vn.edu.hcmue.nckh.user.User;

import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Evaluates survey eligibility and participation readiness against a user's self-declared profile.
 * Note: student profile fields are self-declared (S2-03) and are not verified HCMUE records.
 */
public final class SurveyEligibilityEvaluator {

    public static final String BLOCK_NOT_ACTIVE = "SURVEY_NOT_ACTIVE";
    public static final String BLOCK_OWN_SURVEY = "CREATOR_CANNOT_PARTICIPATE";
    public static final String BLOCK_DEADLINE_PASSED = "SURVEY_DEADLINE_PASSED";
    public static final String BLOCK_FULL = "SURVEY_FULL";
    public static final String BLOCK_PROFILE_INCOMPLETE = "PROFILE_INCOMPLETE_FOR_TARGETING";
    public static final String BLOCK_CRITERIA_NOT_MET = "TARGET_CRITERIA_NOT_MET";

    private SurveyEligibilityEvaluator() {}

    public static String normalizeComparableText(String value) {
        if (value == null) {
            return null;
        }
        String collapsed = Normalizer.normalize(value, Normalizer.Form.NFC)
                .trim()
                .replaceAll("\\s+", " ");
        return collapsed.isEmpty() ? null : collapsed.toLowerCase(Locale.ROOT);
    }

    public static SurveyEligibilityResult evaluate(Survey survey, User user, Instant opNow) {
        return evaluate(survey, user, opNow, 0);
    }

    public static SurveyEligibilityResult evaluate(Survey survey, User user, Instant opNow, int activeAttempts) {
        return evaluate(
                survey.getCreatorId(),
                survey.getStatus(),
                survey.getTargetResponses() == null ? 0 : survey.getTargetResponses(),
                survey.getCurrentResponses() == null ? 0 : survey.getCurrentResponses(),
                activeAttempts,
                survey.getDeadlineAt(),
                survey.getTargetFaculty(),
                survey.getTargetMajor(),
                survey.getTargetAcademicYear(),
                survey.getTargetBatch(),
                user,
                opNow
        );
    }

    public static SurveyEligibilityResult evaluate(
            Long creatorId,
            String status,
            int targetResponses,
            int currentResponses,
            Instant deadlineAt,
            String targetFaculty,
            String targetMajor,
            Integer targetAcademicYear,
            Integer targetBatch,
            User user,
            Instant opNow
    ) {
        return evaluate(
                creatorId,
                status,
                targetResponses,
                currentResponses,
                0,
                deadlineAt,
                targetFaculty,
                targetMajor,
                targetAcademicYear,
                targetBatch,
                user,
                opNow
        );
    }

    public static SurveyEligibilityResult evaluate(
            Long creatorId,
            String status,
            int targetResponses,
            int currentResponses,
            int activeAttempts,
            Instant deadlineAt,
            String targetFaculty,
            String targetMajor,
            Integer targetAcademicYear,
            Integer targetBatch,
            User user,
            Instant opNow
    ) {
        int occupied = currentResponses + Math.max(0, activeAttempts);
        int remainingSlots = Math.max(0, targetResponses - occupied);
        boolean deadlinePassed = deadlineAt != null && !deadlineAt.isAfter(opNow);
        boolean ownSurvey = user != null && creatorId != null && creatorId.equals(user.getId());

        List<String> reasons = new ArrayList<>();
        boolean missingProfileField = false;
        boolean mismatch = false;

        String reqFaculty = normalizeComparableText(targetFaculty);
        if (reqFaculty != null) {
            String userFaculty = user == null ? null : normalizeComparableText(user.getFacultyName());
            if (userFaculty == null) {
                missingProfileField = true;
                reasons.add("Bạn chưa khai báo khoa trong hồ sơ tự khai (yêu cầu: " + targetFaculty.trim() + ").");
            } else if (!reqFaculty.equals(userFaculty)) {
                mismatch = true;
                reasons.add("Yêu cầu khoa \"" + targetFaculty.trim() + "\" (hồ sơ tự khai hiện tại: \"" + user.getFacultyName().trim() + "\").");
            }
        }

        String reqMajor = normalizeComparableText(targetMajor);
        if (reqMajor != null) {
            String userMajor = user == null ? null : normalizeComparableText(user.getMajorName());
            if (userMajor == null) {
                missingProfileField = true;
                reasons.add("Bạn chưa khai báo ngành học trong hồ sơ tự khai (yêu cầu: " + targetMajor.trim() + ").");
            } else if (!reqMajor.equals(userMajor)) {
                mismatch = true;
                reasons.add("Yêu cầu ngành \"" + targetMajor.trim() + "\" (hồ sơ tự khai hiện tại: \"" + user.getMajorName().trim() + "\").");
            }
        }

        if (targetAcademicYear != null) {
            Integer userYear = user == null ? null : user.getAcademicYear();
            if (userYear == null) {
                missingProfileField = true;
                reasons.add("Bạn chưa khai báo năm học trong hồ sơ tự khai (yêu cầu: Năm " + targetAcademicYear + ").");
            } else if (!Objects.equals(targetAcademicYear, userYear)) {
                mismatch = true;
                reasons.add("Yêu cầu sinh viên Năm " + targetAcademicYear + " (hồ sơ tự khai hiện tại: Năm " + userYear + ").");
            }
        }

        if (targetBatch != null) {
            Integer userBatch = user == null ? null : user.getBatch();
            if (userBatch == null) {
                missingProfileField = true;
                reasons.add("Bạn chưa khai báo khóa tuyển sinh trong hồ sơ tự khai (yêu cầu: Khóa " + targetBatch + ").");
            } else if (!Objects.equals(targetBatch, userBatch)) {
                mismatch = true;
                reasons.add("Yêu cầu sinh viên Khóa " + targetBatch + " (hồ sơ tự khai hiện tại: Khóa " + userBatch + ").");
            }
        }

        boolean eligibleByProfile = !missingProfileField && !mismatch;
        boolean isActive = "ACTIVE".equalsIgnoreCase(status);

        String blockReason = null;
        if (!isActive) {
            blockReason = BLOCK_NOT_ACTIVE;
        } else if (ownSurvey) {
            blockReason = BLOCK_OWN_SURVEY;
        } else if (deadlinePassed) {
            blockReason = BLOCK_DEADLINE_PASSED;
        } else if (remainingSlots <= 0) {
            blockReason = BLOCK_FULL;
        } else if (mismatch) {
            blockReason = BLOCK_CRITERIA_NOT_MET;
        } else if (missingProfileField) {
            blockReason = BLOCK_PROFILE_INCOMPLETE;
        }

        boolean acceptingParticipation = blockReason == null;
        return new SurveyEligibilityResult(
                remainingSlots,
                deadlinePassed,
                ownSurvey,
                eligibleByProfile,
                reasons,
                acceptingParticipation,
                blockReason
        );
    }
}
