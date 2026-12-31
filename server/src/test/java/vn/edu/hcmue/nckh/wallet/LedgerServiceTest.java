package vn.edu.hcmue.nckh.wallet;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import vn.edu.hcmue.nckh.admin.AuditLogService;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.wallet.dto.AdminTestCreditRequest;
import vn.edu.hcmue.nckh.wallet.dto.LedgerEntryResponse;
import vn.edu.hcmue.nckh.wallet.dto.LedgerJournalResponse;
import vn.edu.hcmue.nckh.wallet.dto.ReverseJournalRequest;
import vn.edu.hcmue.nckh.wallet.dto.WalletHoldResponse;
import vn.edu.hcmue.nckh.wallet.dto.WalletSummaryResponse;
import vn.edu.hcmue.nckh.wallet.dto.WalletTransactionResponse;
import vn.edu.hcmue.nckh.wallet.dto.WithdrawalRequest;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LedgerServiceTest {

    private LedgerService serviceWithMode(String releaseMode, boolean testCreditEnabled) {
        return new LedgerService(
                mock(JdbcTemplate.class),
                mock(AuditLogService.class),
                new ObjectMapper(),
                releaseMode,
                testCreditEnabled
        );
    }

    @Test
    void assertBalancedAcceptsEqualDebitAndCreditTotals() {
        LedgerService service = serviceWithMode("SIMULATED", true);
        long total = service.assertBalanced(List.of(
                new LedgerEntrySpec(null, "mock_cash_source", "DEBIT", 150_000L, null, null),
                new LedgerEntrySpec(1L, "creator_available", "CREDIT", 100_000L, 100_000L, null),
                new LedgerEntrySpec(2L, "survey_free", "CREDIT", 50_000L, 50_000L, null)
        ));
        assertThat(total).isEqualTo(150_000L);
    }

    @Test
    void assertBalancedRejectsUnbalancedNonPositiveInvalidDirectionAndOverflow() {
        LedgerService service = serviceWithMode("SIMULATED", true);

        assertThatThrownBy(() -> service.assertBalanced(List.of(
                new LedgerEntrySpec(null, "mock_cash_source", "DEBIT", 100_000L, null, null),
                new LedgerEntrySpec(1L, "creator_available", "CREDIT", 99_999L, 99_999L, null)
        ))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unbalanced");

        assertThatThrownBy(() -> service.assertBalanced(List.of(
                new LedgerEntrySpec(null, "mock_cash_source", "DEBIT", 0L, null, null),
                new LedgerEntrySpec(1L, "creator_available", "CREDIT", 0L, 0L, null)
        ))).isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_AMOUNT"));

        assertThatThrownBy(() -> service.assertBalanced(List.of(
                new LedgerEntrySpec(null, "mock_cash_source", "SIDEWAYS", 100L, null, null)
        ))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("direction");

        assertThatThrownBy(() -> service.assertBalanced(List.of(
                new LedgerEntrySpec(null, "mock_cash_source", "DEBIT", Long.MAX_VALUE, null, null),
                new LedgerEntrySpec(null, "mock_cash_source", "DEBIT", 1L, null, null),
                new LedgerEntrySpec(1L, "creator_available", "CREDIT", Long.MAX_VALUE, Long.MAX_VALUE, null)
        ))).isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo("AMOUNT_OVERFLOW");
                });
    }

    @Test
    void testCreditGuardFailsClosedOutsideSimulatedOrWhenDisabled() {
        LedgerService realMode = serviceWithMode("REAL", true);
        assertThatThrownBy(realMode::assertSimulatedTestCreditAllowed)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("SIMULATED_MODE_REQUIRED");
                });

        LedgerService disabled = serviceWithMode("SIMULATED", false);
        assertThatThrownBy(disabled::assertSimulatedTestCreditAllowed)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(be.getErrorCode()).isEqualTo("TEST_CREDIT_DISABLED");
                });
    }

    @Test
    void grantTestCreditValidatesInputsAndReturnsNotFoundForMissingTargetUser() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LedgerService service = new LedgerService(jdbc, mock(AuditLogService.class), new ObjectMapper(), "SIMULATED", true);
        User admin = new User();
        admin.setId(1L);
        admin.setRole("ADMIN");
        admin.setAccountStatus("ACTIVE");

        assertThatThrownBy(() -> service.grantTestCredit(admin, new AdminTestCreditRequest(0L, 1000L, "Valid reason", "k1"), "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("VALIDATION_ERROR"));

        assertThatThrownBy(() -> service.grantTestCredit(admin, new AdminTestCreditRequest(2L, 0L, "Valid reason", "k2"), "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_AMOUNT"));

        assertThatThrownBy(() -> service.grantTestCredit(admin, new AdminTestCreditRequest(2L, 100_000_001L, "Valid reason", "k3"), "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_AMOUNT"));

        assertThatThrownBy(() -> service.grantTestCredit(admin, new AdminTestCreditRequest(2L, 1000L, "no", "k4"), "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("VALIDATION_ERROR"));

        assertThatThrownBy(() -> service.grantTestCredit(admin, new AdminTestCreditRequest(2L, 1000L, "a".repeat(501), "k5"), "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("VALIDATION_ERROR"));

        assertThatThrownBy(() -> service.grantTestCredit(admin, new AdminTestCreditRequest(2L, 1000L, "Valid reason", "  "), "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("VALIDATION_ERROR"));

        when(jdbc.query(anyString(), any(ResultSetExtractor.class), any())).thenReturn(null);
        when(jdbc.queryForList(anyString(), eq(String.class), any())).thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(999L))).thenReturn(0);

        assertThatThrownBy(() -> service.grantTestCredit(admin, new AdminTestCreditRequest(999L, 1000L, "Missing target", "k6"), "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(be.getErrorCode()).isEqualTo("USER_NOT_FOUND");
                });
    }

    @Test
    void walletAndLedgerTypesNeverUseFloatingPoint() {
        List<Class<?>> types = List.of(
                Wallet.class,
                Transaction.class,
                LedgerEntrySpec.class,
                LedgerService.class,
                WalletService.class,
                WalletController.class,
                AdminLedgerController.class,
                WalletTransactionResponse.class,
                WalletHoldResponse.class,
                WalletSummaryResponse.class,
                LedgerEntryResponse.class,
                LedgerJournalResponse.class,
                AdminTestCreditRequest.class,
                ReverseJournalRequest.class,
                WithdrawalRequest.class
        );

        for (Class<?> type : types) {
            for (Field field : type.getDeclaredFields()) {
                assertThat(isFloatingPoint(field.getType()))
                        .as("Field %s.%s must not be floating-point", type.getSimpleName(), field.getName())
                        .isFalse();
            }
            if (type.isRecord()) {
                for (RecordComponent component : type.getRecordComponents()) {
                    assertThat(isFloatingPoint(component.getType()))
                            .as("Record component %s.%s must not be floating-point", type.getSimpleName(), component.getName())
                            .isFalse();
                }
            }
            for (Method method : type.getDeclaredMethods()) {
                assertThat(isFloatingPoint(method.getReturnType()))
                        .as("Method return %s.%s must not be floating-point", type.getSimpleName(), method.getName())
                        .isFalse();
                for (Class<?> param : method.getParameterTypes()) {
                    assertThat(isFloatingPoint(param))
                            .as("Method parameter %s.%s must not be floating-point", type.getSimpleName(), method.getName())
                            .isFalse();
                }
            }
        }
    }

    private static boolean isFloatingPoint(Class<?> type) {
        return type == float.class || type == Float.class || type == double.class || type == Double.class;
    }
}
