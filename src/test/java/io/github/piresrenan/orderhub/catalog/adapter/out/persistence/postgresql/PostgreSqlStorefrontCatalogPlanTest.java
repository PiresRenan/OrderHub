package io.github.piresrenan.orderhub.catalog.adapter.out.persistence.postgresql;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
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
 * Why: a page of the Customer catalog of OH-046 (#80) must cost the same however large the Catalog is.
 * Scenario: 10 000 ACTIVE and 2 000 INACTIVE Variants in one Tenant, first with one price and then with all of them.
 * Covers: the plans of the exact window and price statements, at the start and in the middle.
 * Prevents: a sort or a scan of the whole Catalog for one page.
 */
@Testcontainers
class PostgreSqlStorefrontCatalogPlanTest {
    private static final String INDEX = "ix_catalog_product_variants_active";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void everyWindowReadsThePartialIndexInOrderWithOneOrEveryVariantPriced() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(source).locations("classpath:db/migration").load().migrate();
        var jdbc = new JdbcTemplate(source);
        var tenant = UUID.randomUUID();
        jdbc.update("INSERT INTO catalog.products (tenant_id, id, name, slug, status) "
                + "SELECT ?, gen_random_uuid(), 'Synthetic', 'synthetic-' || n, 'ACTIVE' "
                + "FROM generate_series(1, 1000) AS n", tenant);
        jdbc.update("""
                INSERT INTO catalog.product_variants (tenant_id, id, product_id, sku, status)
                SELECT p.tenant_id, gen_random_uuid(), p.id, p.slug || '-' || n,
                       CASE WHEN n <= 10 THEN 'ACTIVE' ELSE 'INACTIVE' END
                FROM catalog.products p CROSS JOIN generate_series(1, 12) AS n
                WHERE p.tenant_id = ?
                """, tenant);
        var middle = jdbc.queryForObject("SELECT id FROM catalog.product_variants WHERE tenant_id = ? "
                + "AND status = 'ACTIVE' ORDER BY id OFFSET 5000 LIMIT 1", UUID.class, tenant);

        jdbc.update("INSERT INTO catalog.variant_base_prices (tenant_id, variant_id, currency_code, minor_units) "
                + "VALUES (?, ?, 'BRL', 1)", tenant, middle);
        measure(jdbc, "one-price", tenant, middle);

        jdbc.update("INSERT INTO catalog.variant_base_prices (tenant_id, variant_id, currency_code, minor_units) "
                + "SELECT tenant_id, id, 'BRL', 1 FROM catalog.product_variants WHERE tenant_id = ? AND id <> ?",
                tenant, middle);
        measure(jdbc, "all-priced", tenant, middle);
    }

    private static void measure(JdbcTemplate jdbc, String name, UUID tenant, UUID middle) {
        jdbc.execute("ANALYZE catalog.products");
        jdbc.execute("ANALYZE catalog.product_variants");
        jdbc.execute("ANALYZE catalog.variant_base_prices");

        var first = check(name + " window-first", plan(jdbc, PostgreSqlReadSellableVariantCandidates.FIRST_SQL,
                tenant, 101));
        assertThat(first).contains(INDEX);
        var after = check(name + " window-middle", plan(jdbc, PostgreSqlReadSellableVariantCandidates.AFTER_SQL,
                tenant, middle, 101));
        assertThat(after).contains(INDEX);

        for (var start : new UUID[] {new UUID(0, 0), middle}) {
            var ids = new ArrayList<>(jdbc.queryForList("SELECT id FROM catalog.product_variants WHERE tenant_id = ? "
                    + "AND status = 'ACTIVE' AND id >= ? ORDER BY id LIMIT 100", UUID.class, tenant, start));
            var prices = jdbc.query(connection -> {
                PreparedStatement statement = connection.prepareStatement(
                        "EXPLAIN (ANALYZE, BUFFERS) " + PostgreSqlReadBasePrices.PRICES_SQL);
                statement.setObject(1, tenant);
                statement.setString(2, "BRL");
                statement.setArray(3, connection.createArrayOf("uuid", ids.toArray()));
                return statement;
            }, (row, index) -> text(row));
            var priced = check(name + " prices", String.join("\n", prices));
            // With a single row in the table the planner rightly reads it directly.
            if (name.equals("all-priced")) {
                assertThat(priced).contains("pk_catalog_variant_base_prices");
            }
        }
    }

    private static String text(java.sql.ResultSet row) throws SQLException {
        return row.getString(1);
    }

    private static String check(String name, String plan) {
        System.out.println("PLAN " + name + "\nPLAN " + plan.replace("\n", "\nPLAN "));
        assertThat(plan).as(name).doesNotContain("Sort  (").doesNotContain("Seq Scan on product_variants");
        return plan;
    }

    private static String plan(JdbcTemplate jdbc, String sql, Object... arguments) {
        return String.join("\n", jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + sql, String.class, arguments));
    }
}
