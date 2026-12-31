package vn.edu.hcmue.nckh.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class PostgreSqlSmokeIT {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mvc;

    @Test
    void migratesPostgresAndValidatesHibernateMappings() {
        assertThat(jdbc.queryForObject("select version()", String.class)).startsWith("PostgreSQL 16.");
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where success = false", Integer.class)).isZero();
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '1' and success = true",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '2' and success = true",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '3' and success = true",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '4' and success = true",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '5' and success = true",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '6' and success = true",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '7' and success = true",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '8' and success = true",
                Integer.class)).isEqualTo(1);
        for (String table : new String[]{"users", "research_groups", "auth_sessions", "otps", "otp_rate_limit_events",
                "whitelist_students", "wallets", "transactions", "ledger_journals", "ledger_entries", "wallet_holds",
                "pricing_configs", "surveys", "submissions"}) {
            assertThat(jdbc.queryForObject(
                    "select count(*) from information_schema.tables where table_schema = 'public' and table_name = ?",
                    Integer.class, table)).as(table).isEqualTo(1);
        }
    }

    @Test
    void healthProbesAreAvailableWithoutExposingDetails() throws Exception {
        for (String probe : new String[]{"liveness", "readiness"}) {
            mvc.perform(get("/actuator/health/" + probe))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"))
                    .andExpect(jsonPath("$.components").doesNotExist());
        }
    }

    @Test
    void managementEndpointsOtherThanHealthAreNotPublic() throws Exception {
        mvc.perform(get("/actuator/env"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }
}
