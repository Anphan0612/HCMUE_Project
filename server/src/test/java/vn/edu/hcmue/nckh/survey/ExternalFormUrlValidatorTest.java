package vn.edu.hcmue.nckh.survey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalFormUrlValidatorTest {

    private final ExternalFormUrlValidator validator = new ExternalFormUrlValidator();

    @ParameterizedTest
    @ValueSource(strings = {
            "https://docs.google.com/forms/d/e/1FAIpQLSeExample/viewform?usp=sf_link",
            "https://forms.gle/AbCdEf123456",
            "https://forms.office.com/r/SampleFormId",
            "https://forms.example.invalid/v1",
            "HTTPS://DOCS.GOOGLE.COM/forms/d/e/AbC/viewform?KeepCase=1",
            "https://docs.google.com:443/forms/d/e/AbC/viewform"
    })
    void acceptsValidHttpsExternalFormUrls(String url) {
        String normalized = validator.validateAndNormalize(url);
        assertThat(normalized).startsWith("https://");
    }

    @Test
    void normalizesSchemeAndHostCaseWhilePreservingPathAndQueryCase() {
        String normalized = validator.validateAndNormalize("  HTTPS://Docs.Google.COM/Forms/AbC?X=Yz  ");
        assertThat(normalized).isEqualTo("https://docs.google.com/Forms/AbC?X=Yz");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "   ",
            "http://docs.google.com/forms/d/e/123/viewform",
            "javascript:alert(1)",
            "data:text/html,<script>alert(1)</script>",
            "ftp://forms.example.invalid/form",
            "https://user:pass@docs.google.com/forms/d/e/123/viewform",
            "https://docs.google.com:8443/forms/d/e/123/viewform",
            "https://localhost/form",
            "https://sub.localhost/form",
            "https://survey.local/form",
            "https://api.internal/form",
            "https://router.home.arpa/form",
            "https://127.0.0.1/form",
            "https://10.0.0.1/form",
            "https://169.254.169.254/latest/meta-data",
            "https://192.168.1.10/form",
            "https://[::1]/form",
            "https://2130706433/form",
            "https://docs.google.com./form",
            "https://docs.google.com/form with spaces",
            "https://docs.google.com/form\r\nX-Injected: true",
            "https://evil.com\\docs.google.com/form",
            "https://docs.google.com:/form",
            "https://docs.google.com:0443/form",
            "https://docs.google.com/form\u0085x",
            "https://docs.google.com/form\u200Bx",
            "https://docs.google.com/form\u202Ex",
            "https://intranet/form",
            "https://forms.12345/form"
    })
    void rejectsUnsafeOrNonHttpsUrls(String badUrl) {
        assertThatThrownBy(() -> validator.validateAndNormalize(badUrl))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_EXTERNAL_FORM_URL");
    }

    @Test
    void rejectsNullAndOverlongUrls() {
        assertThatThrownBy(() -> validator.validateAndNormalize(null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_EXTERNAL_FORM_URL");

        String tooLong = "https://docs.google.com/" + "a".repeat(ExternalFormUrlValidator.MAX_URL_LENGTH);
        assertThatThrownBy(() -> validator.validateAndNormalize(tooLong))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_EXTERNAL_FORM_URL");
    }
}
