package vn.edu.hcmue.nckh.infrastructure;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// S1-08 spike tables are isolated from the application's wallets and ledger.
@SpringBootTest
@ActiveProfiles("dev")
class BudgetConcurrencyIT {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void createSpikeTables() {
        jdbc.execute("create table spike_budget (id bigint primary key, available bigint not null check (available >= 0))");
        jdbc.execute("create table spike_posting (id bigint generated always as identity primary key, amount bigint not null)");
        jdbc.update("insert into spike_budget (id, available) values (1, 100)");
    }

    @AfterEach
    void dropSpikeTables() {
        jdbc.execute("drop table if exists spike_posting");
        jdbc.execute("drop table if exists spike_budget");
    }

    @Test
    void failureRollsBackBothBudgetAndPosting() {
        var transaction = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            jdbc.update("update spike_budget set available = available - 80 where id = 1 and available >= 80");
            jdbc.update("insert into spike_posting (amount) values (80)");
            throw new IllegalStateException("Simulated failure after posting");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(jdbc.queryForObject("select available from spike_budget where id = 1", Long.class)).isEqualTo(100L);
        assertThat(jdbc.queryForObject("select count(*) from spike_posting", Integer.class)).isZero();
    }

    @Test
    void twoConcurrentRequestsCannotSpendTheSameBudget() throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var request = (java.util.concurrent.Callable<Integer>) () -> {
                barrier.await(10, TimeUnit.SECONDS);
                return new TransactionTemplate(transactionManager).execute(status -> {
                    int updated = jdbc.update(
                            "update spike_budget set available = available - 80 where id = 1 and available >= 80");
                    if (updated == 1) {
                        jdbc.update("insert into spike_posting (amount) values (80)");
                    }
                    return updated;
                });
            };
            var first = executor.submit(request);
            var second = executor.submit(request);
            assertThat(first.get(15, TimeUnit.SECONDS) + second.get(15, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("select available from spike_budget where id = 1", Long.class)).isEqualTo(20L);
        assertThat(jdbc.queryForObject("select count(*) from spike_posting", Integer.class)).isEqualTo(1);
    }
}
