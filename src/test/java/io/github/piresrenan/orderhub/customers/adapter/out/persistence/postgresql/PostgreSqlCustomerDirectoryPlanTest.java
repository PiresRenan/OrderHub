package io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql;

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
 * Why: the Customer list and the search by reference of OH-046 (#80) must not grow with the number of Customers.
 * Scenario: 5 000 synthetic Customers in each of two Tenants.
 * Covers: the plan of the exact statements of the adapter, at the start, in the middle and by reference.
 * Prevents: a sort or a scan of every profile for one page or one reference.
 */
@Testcontainers
class PostgreSqlCustomerDirectoryPlanTest {
    private static final String KEY = "pk_customer_profiles";
    private static final String REFERENCE_INDEX = "uq_customer_profile_reference";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void thePagesReadTheKeyAndTheReferenceReadsItsIndexWithoutSorting() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(source).locations("classpath:db/migration").load().migrate();
        var jdbc = new JdbcTemplate(source);
        var tenant = UUID.randomUUID();
        for (var each : new UUID[] {tenant, UUID.randomUUID()}) {
            jdbc.update("INSERT INTO customers.customer_profiles (tenant_id, customer_id, reference) "
                    + "SELECT ?, gen_random_uuid(), 'REF-' || n FROM generate_series(1, 5000) AS n", each);
        }
        jdbc.execute("ANALYZE customers.customer_profiles");
        var middle = jdbc.queryForObject("SELECT customer_id FROM customers.customer_profiles WHERE tenant_id = ? "
                + "ORDER BY customer_id OFFSET 2500 LIMIT 1", UUID.class, tenant);

        check("first", KEY, plan(jdbc, PostgreSqlCustomerDirectoryRepository.FIRST_PAGE_SQL, tenant, 51));
        check("middle", KEY, plan(jdbc, PostgreSqlCustomerDirectoryRepository.NEXT_PAGE_SQL, tenant, middle, 51));
        check("reference", REFERENCE_INDEX,
                plan(jdbc, PostgreSqlCustomerDirectoryRepository.BY_REFERENCE_SQL, tenant, "REF-2500", 51));
    }

    private static void check(String name, String index, String plan) {
        System.out.println("PLAN " + name + "\nPLAN " + plan.replace("\n", "\nPLAN "));
        assertThat(plan).as(name).contains(index).doesNotContain("Sort").doesNotContain("Seq Scan on customer_profiles")
                .doesNotContain("Rows Removed by Filter");
    }

    private static String plan(JdbcTemplate jdbc, String sql, Object... arguments) {
        return String.join("\n", jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + sql, String.class, arguments));
    }
}
