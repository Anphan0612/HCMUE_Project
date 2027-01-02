package vn.edu.hcmue.nckh.wallet;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies Gate B fail-closed invariant for S4-01 attempt ledger operations (M-01).
 */
class LedgerServiceGateBTest {

    private final LedgerService realModeLedger = new LedgerService(
            null,
            null,
            new ObjectMapper(),
            "REAL",
            false
    );

    @Test
    void attemptReserveReleaseAndSettleFailClosedOutsideSimulatedMode() {
        assertThatThrownBy(() -> realModeLedger.reserveAttemptBudget(1L, 10L, 20L, 5_000L, 2L, "ATT-AAAAAAAAAAAA", "Test"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SIMULATED_MODE_REQUIRED");
                });

        assertThatThrownBy(() -> realModeLedger.releaseAttemptBudget(1L, 10L, 20L, 5_000L, 2L, "ATT-AAAAAAAAAAAA", "Expired"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SIMULATED_MODE_REQUIRED");
                });

        assertThatThrownBy(() -> realModeLedger.settleSurveyAttemptFromReserved(
                1L, 2L, 10L, 20L, 5_000L, 3_000L, 2_000L, "ATT-AAAAAAAAAAAA", "Test", false
        ))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SIMULATED_MODE_REQUIRED");
                });

        assertThatThrownBy(() -> realModeLedger.moveAttemptReserveToStudentPending(
                1L, 2L, 10L, 20L, 5_000L, 3_000L, 2_000L, "ATT-AAAAAAAAAAAA", "Test", true
        ))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SIMULATED_MODE_REQUIRED");
                });

        assertThatThrownBy(() -> realModeLedger.approvePendingSubmission(
                1L, 2L, 10L, 20L, 5_000L, 3_000L, 2_000L, 1L, "ATT-AAAAAAAAAAAA", "Test", true
        ))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SIMULATED_MODE_REQUIRED");
                });

        assertThatThrownBy(() -> realModeLedger.rejectPendingSubmission(
                1L, 2L, 10L, 20L, 5_000L, 3_000L, 2_000L, 1L, "ATT-AAAAAAAAAAAA", "Test"
        ))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SIMULATED_MODE_REQUIRED");
                });

        assertThatThrownBy(() -> realModeLedger.requestWithdrawal(2L, 30_000L, "TEST-BANK-0001", "wd-gateb-1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SIMULATED_MODE_REQUIRED");
                });

        assertThatThrownBy(() -> realModeLedger.holdBudget(2L, 50_000L, 10L, "Test", "hold-gateb-1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SIMULATED_MODE_REQUIRED");
                });

        assertThatThrownBy(() -> realModeLedger.rewardStudent(2L, 3_000L, 10L, "Test"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SIMULATED_MODE_REQUIRED");
                });
    }
}
