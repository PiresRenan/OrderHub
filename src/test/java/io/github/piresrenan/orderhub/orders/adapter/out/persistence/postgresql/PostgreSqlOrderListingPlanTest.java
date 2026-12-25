package io.github.piresrenan.orderhub.orders.adapter.out.persistence.postgresql;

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
 * Why: the Order lists of OH-046 (#80) must cost the same however long the history grows.
 * Scenario: 100 000 synthetic Orders in one Tenant, half of them of one Customer, three to each date.
 * Covers: the two indexes and the plan of the exact statements of the adapter, at the start and in the middle.
 * Prevents: a sort or a scan of the whole history for one page.
 */
@Testcontainers
class PostgreSqlOrderListingPlanTest {
    private static final String CUSTOMER_INDEX = "ix_orders_tenant_customer_created";
    private static final String TENANT_INDEX = "ix_orders_tenant_created";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void everyPageReadsItsIndexInOrderAtTheStartAndInTheMiddle() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(source).locations("classpath:db/migration").load().migrate();
        var jdbc = new JdbcTemplate(source);
        var tenant = UUID.randomUUID();
        var customer = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO orders.orders (tenant_id, id, customer_id, status, created_at)
                SELECT ?, gen_random_uuid(),
                       CASE WHEN n % 2 = 0 THEN ?::uuid ELSE gen_random_uuid() END, 'CREATED',
                       TIMESTAMPTZ '2026-01-01 00:00:00+00' + (n / 3) * INTERVAL '1 second'
                FROM generate_series(1, 100000) AS n
                """, tenant, customer);
        jdbc.execute("ANALYZE orders.orders");
        var customerMiddle = jdbc.queryForObject("SELECT id FROM orders.orders WHERE tenant_id = ? "
                + "AND customer_id = ? ORDER BY created_at DESC, id DESC OFFSET 25000 LIMIT 1", UUID.class,
                tenant, customer);
        var tenantMiddle = jdbc.queryForObject("SELECT id FROM orders.orders WHERE tenant_id = ? "
                + "ORDER BY created_at DESC, id DESC OFFSET 50000 LIMIT 1", UUID.class, tenant);

        check("customer-first", CUSTOMER_INDEX, plan(jdbc, PostgreSqlOrderListing.CUSTOMER_FIRST_SQL,
                tenant, customer, 51));
        check("customer-middle", CUSTOMER_INDEX, plan(jdbc, PostgreSqlOrderListing.CUSTOMER_BEFORE_SQL,
                tenant, customer, tenant, customer, customerMiddle, 51));
        check("tenant-first", TENANT_INDEX, plan(jdbc, PostgreSqlOrderListing.TENANT_FIRST_SQL, tenant, 51));
        check("tenant-middle", TENANT_INDEX, plan(jdbc, PostgreSqlOrderListing.TENANT_BEFORE_SQL,
                tenant, tenant, tenantMiddle, 51));
    }

    private static void check(String name, String index, String plan) {
        System.out.println("PLAN " + name + "\nPLAN " + plan.replace("\n", "\nPLAN "));
        assertThat(plan).as(name).contains(index).doesNotContain("Sort").doesNotContain("Seq Scan")
                .doesNotContain("Rows Removed by Filter");
    }

    private static String plan(JdbcTemplate jdbc, String sql, Object... arguments) {
        return String.join("\n", jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + sql, String.class, arguments));
    }
}
