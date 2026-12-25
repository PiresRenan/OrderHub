package io.github.piresrenan.orderhub.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * Why: OH-046 (#80) gives an Order a date and a frozen price while the previous application version is still writing.
 * Scenario: a database at V52 holding an Order, then migrated to V59.
 * Covers: no table rewrite, the date of existing rows, the insert of the previous version and the new checks.
 * Prevents: a rewrite under a lock, a broken rollout and a price stored without its currency or outside the range.
 */
@Testcontainers
class OrderPriceMigrationTest {
    private static final String HISTORY = "classpath:db/migration";
    private static final String OLD_ORDER = "INSERT INTO orders.orders (tenant_id, id, customer_id, status) "
            + "VALUES (?, ?, ?, 'CREATED')";
    private static final String OLD_ITEM = "INSERT INTO orders.order_items (tenant_id, order_id, line_number, "
            + "variant_id, quantity) VALUES (?, ?, 0, ?, 1)";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void addsDateAndPriceWithoutRewritingAndKeepsThePreviousInsert() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        flyway(source, "52").migrate();
        var jdbc = new JdbcTemplate(source);
        var tenant = UUID.randomUUID();
        var existing = UUID.randomUUID();
        jdbc.update(OLD_ORDER, tenant, existing, UUID.randomUUID());
        jdbc.update(OLD_ITEM, tenant, existing, UUID.randomUUID());
        var orders = filenode(jdbc, "orders.orders");
        var items = filenode(jdbc, "orders.order_items");

        var result = flyway(source, "59").migrate();

        assertThat(result.targetSchemaVersion).isEqualTo("59");
        assertThat(filenode(jdbc, "orders.orders")).isEqualTo(orders);
        assertThat(filenode(jdbc, "orders.order_items")).isEqualTo(items);
        assertThat(jdbc.queryForObject("SELECT created_at IS NOT NULL AND currency_code IS NULL "
                + "AND total_minor_units IS NULL FROM orders.orders WHERE id = ?", Boolean.class, existing)).isTrue();

        var previous = UUID.randomUUID();
        jdbc.update(OLD_ORDER, tenant, previous, UUID.randomUUID());
        jdbc.update(OLD_ITEM, tenant, previous, UUID.randomUUID());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE conname IN ("
                + "'ck_orders_currency_code', 'ck_orders_price_presence', 'ck_orders_total_minor_units', "
                + "'ck_order_items_unit_price_minor_units') AND convalidated", Integer.class)).isEqualTo(4);
        rejected(jdbc, "UPDATE orders.orders SET currency_code = 'brl', total_minor_units = 1",
                "ck_orders_currency_code");
        rejected(jdbc, "UPDATE orders.orders SET currency_code = 'BRL'", "ck_orders_price_presence");
        rejected(jdbc, "UPDATE orders.orders SET total_minor_units = 1", "ck_orders_price_presence");
        rejected(jdbc, "UPDATE orders.orders SET currency_code = 'BRL', total_minor_units = 9007199254740992",
                "ck_orders_total_minor_units");
        rejected(jdbc, "UPDATE orders.order_items SET unit_price_minor_units = -1",
                "ck_order_items_unit_price_minor_units");
    }

    private static void rejected(JdbcTemplate jdbc, String sql, String constraint) {
        assertThatThrownBy(() -> jdbc.update(sql)).hasMessageContaining(constraint);
    }

    private static Long filenode(JdbcTemplate jdbc, String table) {
        return jdbc.queryForObject("SELECT pg_relation_filenode(?::regclass)", Long.class, table);
    }

    private static Flyway flyway(DriverManagerDataSource source, String target) {
        return Flyway.configure().configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(source).locations(HISTORY).target(target).load();
    }
}
