package vn.edu.hcmue.nckh.common.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void handleGeneralExceptionNeverLeaksInternalMessage() {
        String sensitiveDetail = "DETAIL: Failing row contains (SECRET-CODE-999, user@example.invalid)";
        ResponseEntity<ApiResponse<Void>> response = handler.handleGeneralException(
                new IllegalStateException(sensitiveDetail)
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getErrorCode()).isEqualTo("INTERNAL_SERVER_ERROR");
        assertThat(response.getBody().getMessage())
                .doesNotContain("SECRET-CODE-999")
                .doesNotContain("user@example.invalid")
                .doesNotContain("DETAIL:")
                .contains("mã tham chiếu:");
    }

    @Test
    void sanitizeFieldNameStripsControlCharsAndCapsLength() {
        String longRaw = "abc\r\n\t" + "x".repeat(120);
        String sanitized = GlobalExceptionHandler.sanitizeFieldName(longRaw);
        assertThat(sanitized).hasSize(64).doesNotContain("\r", "\n", "\t");
    }
}
