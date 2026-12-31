package vn.edu.hcmue.nckh.survey;

import org.springframework.http.HttpStatus;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

/**
 * Shared validation constants and helpers mirroring src/services/survey/surveyValidation.ts 1:1.
 */
public final class SurveyValidationRules {

    public static final int TITLE_MIN = 5;
    public static final int TITLE_MAX = 250;
    public static final int DESCRIPTION_MAX = 2000;
    public static final int PURPOSE_MIN = 20;
    public static final int PURPOSE_MAX = 2000;
    public static final int CONSENT_MIN = 20;
    public static final int CONSENT_MAX = 2000;
    public static final int TARGET_TEXT_MAX = 255;
    public static final int ACADEMIC_YEAR_MIN = 1;
    public static final int ACADEMIC_YEAR_MAX = 6;
    public static final int BATCH_MIN = 1;
    public static final int BATCH_MAX = 99;
    public static final int SECRET_CODE_MIN = 6;
    public static final int SECRET_CODE_MAX = 100;
    public static final int MIN_DEADLINE_LEAD_HOURS = 1;
    public static final int MAX_DEADLINE_DAYS = 180;

    private static final Pattern CUSTOM_SECRET_CODE_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{6,100}$");

    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final int GENERATED_CODE_LENGTH = 12; // 60-bit entropy per EXTERNAL_FORM_SPIKE.md
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private SurveyValidationRules() {}

    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static String validateTitle(String rawTitle) {
        String title = trimToNull(rawTitle);
        if (title == null || title.length() < TITLE_MIN || title.length() > TITLE_MAX) {
            throw new BusinessException(
                    "Tiêu đề khảo sát phải từ " + TITLE_MIN + " đến " + TITLE_MAX + " ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_SURVEY_TITLE"
            );
        }
        return title;
    }

    public static String validateOptionalText(String raw, int maxLen, String fieldLabel, String errorCode) {
        String value = trimToNull(raw);
        if (value != null && value.length() > maxLen) {
            throw new BusinessException(
                    fieldLabel + " không được vượt quá " + maxLen + " ký tự.",
                    HttpStatus.BAD_REQUEST,
                    errorCode
            );
        }
        return value;
    }

    public static String requireResearchPurposeForSubmission(String rawPurpose) {
        String purpose = trimToNull(rawPurpose);
        if (purpose == null || purpose.length() < PURPOSE_MIN) {
            throw new BusinessException(
                    "Vui lòng nhập mục đích nghiên cứu tối thiểu " + PURPOSE_MIN + " ký tự trước khi gửi duyệt.",
                    HttpStatus.BAD_REQUEST,
                    "MISSING_RESEARCH_PURPOSE"
            );
        }
        if (purpose.length() > PURPOSE_MAX) {
            throw new BusinessException(
                    "Mục đích nghiên cứu không được vượt quá " + PURPOSE_MAX + " ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "MISSING_RESEARCH_PURPOSE"
            );
        }
        return purpose;
    }

    public static String requireConsentTextForSubmission(String rawConsent) {
        String consent = trimToNull(rawConsent);
        if (consent == null || consent.length() < CONSENT_MIN) {
            throw new BusinessException(
                    "Vui lòng nhập nội dung đồng ý tham gia tối thiểu " + CONSENT_MIN + " ký tự trước khi gửi duyệt.",
                    HttpStatus.BAD_REQUEST,
                    "MISSING_CONSENT_TEXT"
            );
        }
        if (consent.length() > CONSENT_MAX) {
            throw new BusinessException(
                    "Nội dung đồng ý tham gia không được vượt quá " + CONSENT_MAX + " ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "MISSING_CONSENT_TEXT"
            );
        }
        return consent;
    }

    public static Integer validateTargetAcademicYear(Integer year) {
        if (year != null && (year < ACADEMIC_YEAR_MIN || year > ACADEMIC_YEAR_MAX)) {
            throw new BusinessException(
                    "Năm học mục tiêu phải từ năm " + ACADEMIC_YEAR_MIN + " đến năm " + ACADEMIC_YEAR_MAX + ".",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_TARGET_ACADEMIC_YEAR"
            );
        }
        return year;
    }

    public static Integer validateTargetBatch(Integer batch) {
        if (batch != null && (batch < BATCH_MIN || batch > BATCH_MAX)) {
            throw new BusinessException(
                    "Khóa mục tiêu phải từ " + BATCH_MIN + " đến " + BATCH_MAX + ".",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_TARGET_BATCH"
            );
        }
        return batch;
    }

    public static void validateOptionalDeadline(Instant deadlineAt, Instant opNow) {
        if (deadlineAt == null) {
            return;
        }
        Instant minAllowed = opNow.plus(Duration.ofHours(MIN_DEADLINE_LEAD_HOURS));
        Instant maxAllowed = opNow.plus(Duration.ofDays(MAX_DEADLINE_DAYS));
        if (deadlineAt.isBefore(minAllowed)) {
            throw new BusinessException(
                    "Hạn chót thu thập phải sau thời điểm hiện tại ít nhất " + MIN_DEADLINE_LEAD_HOURS + " giờ.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_DEADLINE"
            );
        }
        if (deadlineAt.isAfter(maxAllowed)) {
            throw new BusinessException(
                    "Hạn chót thu thập không được quá " + MAX_DEADLINE_DAYS + " ngày kể từ hôm nay.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_DEADLINE"
            );
        }
    }

    public static String resolveOrGenerateCompletionCode(String rawCode) {
        String code = trimToNull(rawCode);
        if (code == null) {
            return generateCompletionCode();
        }
        if (code.length() < SECRET_CODE_MIN || code.length() > SECRET_CODE_MAX
                || !CUSTOM_SECRET_CODE_PATTERN.matcher(code).matches()) {
            throw new BusinessException(
                    "Mã xác nhận hoàn thành phải từ " + SECRET_CODE_MIN + " đến " + SECRET_CODE_MAX
                            + " ký tự và chỉ gồm chữ cái, số, dấu gạch nối (-) hoặc gạch dưới (_).",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_COMPLETION_CODE_FORMAT"
            );
        }
        return code;
    }

    public static String generateCompletionCode() {
        StringBuilder sb = new StringBuilder(GENERATED_CODE_LENGTH);
        for (int i = 0; i < GENERATED_CODE_LENGTH; i++) {
            sb.append(BASE32_ALPHABET.charAt(SECURE_RANDOM.nextInt(BASE32_ALPHABET.length())));
        }
        return sb.toString();
    }
}
