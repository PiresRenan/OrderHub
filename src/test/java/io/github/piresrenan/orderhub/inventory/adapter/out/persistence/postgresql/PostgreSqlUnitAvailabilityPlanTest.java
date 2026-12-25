package io.github.piresrenan.orderhub.inventory.adapter.out.persistence.postgresql;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Why: the availability of a page of the Customer catalog (OH-046, #80) must not read every position of a Tenant.
 * Scenario: 10 000 positions in one Tenant and 100 Variants asked at once.
 * Covers: the plan of the exact statement of the adapter.
 * Prevents: a scan of the whole stock for one page.
 */
@Testcontainers
class PostgreSqlUnitAvailabilityPlanTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void onlyTheAskedPositionsAreRead() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(source).locations("classpath:db/migration").load().migrate();
        var jdbc = new JdbcTemplate(source);
        var tenant = UUID.randomUUID();
        jdbc.update("INSERT INTO inventory.tenant_policies (tenant_id, policy) VALUES (?, 'DENY')", tenant);
        jdbc.update("INSERT INTO inventory.inventory_positions (tenant_id, variant_id, on_hand, committed, "
                + "backordered, safety_stock) SELECT ?, gen_random_uuid(), 5, 0, 0, 0 "
                + "FROM generate_series(1, 10000) AS n", tenant);
        jdbc.execute("ANALYZE inventory.inventory_positions");
        jdbc.execute("ANALYZE inventory.tenant_policies");
        var ids = jdbc.queryForList("SELECT variant_id FROM inventory.inventory_positions WHERE tenant_id = ? "
                + "ORDER BY variant_id OFFSET 5000 LIMIT 100", UUID.class, tenant);

        var plan = String.join("\n", jdbc.query(connection -> {
            var statement = connection.prepareStatement(
                    "EXPLAIN (ANALYZE, BUFFERS) " + PostgreSqlReadUnitAvailability.AVAILABLE_SQL);
            statement.setObject(1, tenant);
            statement.setArray(2, connection.createArrayOf("uuid", ids.toArray()));
            return statement;
        }, (row, index) -> row.getString(1)));

        System.out.println("PLAN availability\nPLAN " + plan.replace("\n", "\nPLAN "));
        assertThat(plan).contains("pk_inventory_positions").doesNotContain("Seq Scan on inventory_positions");
    }
}
