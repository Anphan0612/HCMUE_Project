package vn.edu.hcmue.nckh.survey;

import org.junit.jupiter.api.Test;
import vn.edu.hcmue.nckh.user.User;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class SurveyEligibilityEvaluatorTest {

    private static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");

    private static User student(Long id, String faculty, String major, Integer year, Integer batch) {
        User u = new User();
        u.setId(id);
        u.setEmail("sv" + id + "@example.invalid");
        u.setFullName("Student " + id);
        u.setFacultyName(faculty);
        u.setMajorName(major);
        u.setAcademicYear(year);
        u.setBatch(batch);
        return u;
    }

    @Test
    void openActiveSurveyAcceptsEligibleStudent() {
        User viewer = student(2L, null, null, null, null);
        SurveyEligibilityResult result = SurveyEligibilityEvaluator.evaluate(
                1L, "ACTIVE", 20, 5, NOW.plus(Duration.ofDays(3)),
                null, null, null, null, viewer, NOW
        );
        assertThat(result.remainingSlots()).isEqualTo(15);
        assertThat(result.deadlinePassed()).isFalse();
        assertThat(result.ownSurvey()).isFalse();
        assertThat(result.eligibleByProfile()).isTrue();
        assertThat(result.acceptingParticipation()).isTrue();
        assertThat(result.participationBlockReason()).isNull();
        assertThat(result.eligibilityReasons()).isEmpty();
    }

    @Test
    void normalizesUnicodeNfcWhitespaceAndCase() {
        // Decomposed Vietnamese (NFD) vs precomposed (NFC) with extra spaces
        String targetMajorNfd = "  S\u01b0   ph\u0061\u0323m Tin  ";
        String userMajorNfc = "sư phạm tin";
        User viewer = student(2L, "Công nghệ   thông tin", userMajorNfc, 3, 49);

        SurveyEligibilityResult result = SurveyEligibilityEvaluator.evaluate(
                1L, "ACTIVE", 10, 0, NOW.plus(Duration.ofDays(2)),
                "công nghệ thông tin", targetMajorNfd, 3, 49, viewer, NOW
        );
        assertThat(result.eligibleByProfile()).isTrue();
        assertThat(result.acceptingParticipation()).isTrue();
    }

    @Test
    void missingSelfDeclaredProfileFieldsBlocksWithProfileIncomplete() {
        User viewer = student(2L, "CNTT", null, null, null);

        SurveyEligibilityResult result = SurveyEligibilityEvaluator.evaluate(
                1L, "ACTIVE", 10, 0, NOW.plus(Duration.ofDays(2)),
                "CNTT", "Sư phạm Tin", 2, null, viewer, NOW
        );
        assertThat(result.eligibleByProfile()).isFalse();
        assertThat(result.acceptingParticipation()).isFalse();
        assertThat(result.participationBlockReason()).isEqualTo(SurveyEligibilityEvaluator.BLOCK_PROFILE_INCOMPLETE);
        assertThat(result.eligibilityReasons()).hasSize(2);
    }

    @Test
    void mismatchedCriteriaTakesPrecedenceOverMissingProfileField() {
        User viewer = student(2L, "Khoa Toán", null, 4, null);

        SurveyEligibilityResult result = SurveyEligibilityEvaluator.evaluate(
                1L, "ACTIVE", 10, 0, NOW.plus(Duration.ofDays(2)),
                "Khoa CNTT", "Sư phạm Tin", 4, null, viewer, NOW
        );
        assertThat(result.eligibleByProfile()).isFalse();
        assertThat(result.acceptingParticipation()).isFalse();
        assertThat(result.participationBlockReason()).isEqualTo(SurveyEligibilityEvaluator.BLOCK_CRITERIA_NOT_MET);
        assertThat(result.eligibilityReasons()).hasSize(2);
    }

    @Test
    void nonActiveStatusesAlwaysBlockParticipation() {
        User viewer = student(2L, "CNTT", "Tin", 2, 49);
        for (String status : new String[] {"DRAFT", "PENDING_APPROVAL", "PAUSED", "COMPLETED", "CLOSED", "REJECTED", "CANCELLED"}) {
            SurveyEligibilityResult result = SurveyEligibilityEvaluator.evaluate(
                    1L, status, 10, 0, NOW.plus(Duration.ofDays(2)),
                    null, null, null, null, viewer, NOW
            );
            assertThat(result.acceptingParticipation()).as("status=%s", status).isFalse();
            assertThat(result.participationBlockReason()).as("status=%s", status).isEqualTo(SurveyEligibilityEvaluator.BLOCK_NOT_ACTIVE);
        }
    }

    @Test
    void ownSurveyExpiredDeadlineAndFullCapacityRespectPriority() {
        User creator = student(1L, null, null, null, null);
        SurveyEligibilityResult own = SurveyEligibilityEvaluator.evaluate(
                1L, "ACTIVE", 10, 10, NOW.minus(Duration.ofMinutes(1)),
                null, null, null, null, creator, NOW
        );
        assertThat(own.ownSurvey()).isTrue();
        assertThat(own.participationBlockReason()).isEqualTo(SurveyEligibilityEvaluator.BLOCK_OWN_SURVEY);

        User other = student(2L, null, null, null, null);
        SurveyEligibilityResult expired = SurveyEligibilityEvaluator.evaluate(
                1L, "ACTIVE", 10, 10, NOW,
                null, null, null, null, other, NOW
        );
        assertThat(expired.deadlinePassed()).isTrue();
        assertThat(expired.participationBlockReason()).isEqualTo(SurveyEligibilityEvaluator.BLOCK_DEADLINE_PASSED);

        SurveyEligibilityResult full = SurveyEligibilityEvaluator.evaluate(
                1L, "ACTIVE", 10, 10, NOW.plus(Duration.ofDays(1)),
                null, null, null, null, other, NOW
        );
        assertThat(full.remainingSlots()).isZero();
        assertThat(full.participationBlockReason()).isEqualTo(SurveyEligibilityEvaluator.BLOCK_FULL);
    }

    @Test
    void handlesBatchUserNullWhitespaceTargetsNullDeadlineOverCapacityAndLowercaseStatus() {
        User missingBatch = student(2L, null, null, null, null);
        SurveyEligibilityResult batchMissing = SurveyEligibilityEvaluator.evaluate(
                1L, "active", 10, 15, null,
                "\t \n ", "   ", null, 49, missingBatch, NOW
        );
        assertThat(batchMissing.remainingSlots()).isZero();
        assertThat(batchMissing.deadlinePassed()).isFalse();
        assertThat(batchMissing.eligibleByProfile()).isFalse();
        assertThat(batchMissing.participationBlockReason()).isEqualTo(SurveyEligibilityEvaluator.BLOCK_FULL);

        SurveyEligibilityResult batchMissingWithSlots = SurveyEligibilityEvaluator.evaluate(
                1L, "active", 10, 2, null,
                "\t \n ", "   ", null, 49, missingBatch, NOW
        );
        assertThat(batchMissingWithSlots.participationBlockReason())
                .isEqualTo(SurveyEligibilityEvaluator.BLOCK_PROFILE_INCOMPLETE);

        User wrongBatch = student(3L, null, null, null, 50);
        SurveyEligibilityResult batchMismatch = SurveyEligibilityEvaluator.evaluate(
                1L, "ACTIVE", 10, 2, null,
                null, null, null, 49, wrongBatch, NOW
        );
        assertThat(batchMismatch.participationBlockReason())
                .isEqualTo(SurveyEligibilityEvaluator.BLOCK_CRITERIA_NOT_MET);

        SurveyEligibilityResult nullUserOpen = SurveyEligibilityEvaluator.evaluate(
                1L, "ACTIVE", 10, 2, null,
                null, null, null, null, null, NOW
        );
        assertThat(nullUserOpen.acceptingParticipation()).isTrue();
        assertThat(nullUserOpen.ownSurvey()).isFalse();
    }
}
