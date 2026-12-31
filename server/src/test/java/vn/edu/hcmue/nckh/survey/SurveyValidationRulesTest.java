package vn.edu.hcmue.nckh.survey;

import org.junit.jupiter.api.Test;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SurveyValidationRulesTest {

    @Test
    void validatesTitleBounds() {
        assertThat(SurveyValidationRules.validateTitle("  Khảo sát học tập  ")).isEqualTo("Khảo sát học tập");

        assertThatThrownBy(() -> SurveyValidationRules.validateTitle("abcd"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_SURVEY_TITLE");

        assertThatThrownBy(() -> SurveyValidationRules.validateTitle("a".repeat(SurveyValidationRules.TITLE_MAX + 1)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_SURVEY_TITLE");
    }

    @Test
    void requiresPurposeAndConsentMinimumLengthForSubmission() {
        String validText = "Đề tài nghiên cứu khoa học sinh viên phi định danh, tự nguyện tham gia.";
        assertThat(SurveyValidationRules.requireResearchPurposeForSubmission(validText)).isEqualTo(validText);
        assertThat(SurveyValidationRules.requireConsentTextForSubmission(validText)).isEqualTo(validText);

        assertThatThrownBy(() -> SurveyValidationRules.requireResearchPurposeForSubmission("   "))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("MISSING_RESEARCH_PURPOSE");

        assertThatThrownBy(() -> SurveyValidationRules.requireResearchPurposeForSubmission("Qua ngan"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("MISSING_RESEARCH_PURPOSE");

        assertThatThrownBy(() -> SurveyValidationRules.requireConsentTextForSubmission("Chua du 20 ky tu"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("MISSING_CONSENT_TEXT");
    }

    @Test
    void validatesAcademicYearAndDeadlineBounds() {
        assertThat(SurveyValidationRules.validateTargetAcademicYear(null)).isNull();
        assertThat(SurveyValidationRules.validateTargetAcademicYear(1)).isEqualTo(1);
        assertThat(SurveyValidationRules.validateTargetAcademicYear(6)).isEqualTo(6);

        assertThatThrownBy(() -> SurveyValidationRules.validateTargetAcademicYear(0))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_TARGET_ACADEMIC_YEAR");
        assertThatThrownBy(() -> SurveyValidationRules.validateTargetAcademicYear(7))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_TARGET_ACADEMIC_YEAR");

        Instant now = Instant.parse("2026-12-31T06:00:00Z");
        SurveyValidationRules.validateOptionalDeadline(null, now);
        SurveyValidationRules.validateOptionalDeadline(now.plus(Duration.ofHours(2)), now);
        SurveyValidationRules.validateOptionalDeadline(now.plus(Duration.ofDays(30)), now);

        assertThatThrownBy(() -> SurveyValidationRules.validateOptionalDeadline(now.plus(Duration.ofMinutes(30)), now))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_DEADLINE");
        assertThatThrownBy(() -> SurveyValidationRules.validateOptionalDeadline(now.plus(Duration.ofDays(181)), now))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_DEADLINE");
    }

    @Test
    void generatesUniform12CharBase32CompletionCodes() {
        Set<String> generated = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            String code = SurveyValidationRules.resolveOrGenerateCompletionCode(null);
            assertThat(code).matches("^[A-Z2-7]{12}$");
            generated.add(code);
        }
        assertThat(generated).hasSize(100);
        assertThat(SurveyValidationRules.resolveOrGenerateCompletionCode("  CUSTOM_CODE_01  "))
                .isEqualTo("CUSTOM_CODE_01");

        for (String badCode : new String[]{"1", "short", "bad space", "bad!@#code", "a".repeat(101)}) {
            assertThatThrownBy(() -> SurveyValidationRules.resolveOrGenerateCompletionCode(badCode))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo("INVALID_COMPLETION_CODE_FORMAT");
        }
    }
}
