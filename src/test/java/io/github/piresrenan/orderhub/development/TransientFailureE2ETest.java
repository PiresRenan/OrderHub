package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Why: a client must be able to tell a failure it can repeat from a defect, and a repeat must really succeed.
 * Covers: a stock row held by another connection, the retry with the same key once it is released, the answer of an
 * exhausted pool on a catalog route.
 * Prevents: a lock timeout answered as {@code 500} (#72).
 */
class TransientFailureE2ETest {
    private static SeededE2E e2e;

    @BeforeAll static void start() throws Exception { e2e = SeededE2E.start(); }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    private Map<String, Object> body() {
        return Map.of("customerId", e2e.customer("alpha-linked"), "items", List.of(
                Map.of("variantId", e2e.variant("alpha", "PAPER-A4"), "quantity", 1)));
    }

    private Connection holdStock() throws Exception {
        var holder = e2e.jdbc.getDataSource().getConnection();
        holder.setAutoCommit(false);
        try (var statement = holder.prepareStatement("SELECT 1 FROM inventory.inventory_positions "
                + "WHERE tenant_id = ? AND variant_id = ? FOR UPDATE")) {
            statement.setObject(1, UUID.fromString(e2e.tenant("alpha")));
            statement.setObject(2, UUID.fromString(e2e.variant("alpha", "PAPER-A4")));
            statement.executeQuery().close();
        }
        return holder;
    }

    @Test
    void aStockRowHeldByAnotherConnectionAnswersRetryableAndTheRepeatWritesAfterRelease() throws Exception {
        var key = "stock-" + UUID.randomUUID();
        var token = e2e.token("customer");
        var holder = holdStock();
        try {
            var refused = e2e.raw("POST", "/orders", token, e2e.tenant("alpha"), body(), key);

            assertThat(refused.statusCode()).isEqualTo(503);
            assertThat(refused.headers().firstValue("Retry-After")).contains("1");
            assertThat(refused.body()).contains("\"code\":\"TEMPORARILY_UNAVAILABLE\"");
        } finally {
            holder.rollback();
            holder.close();
        }

        e2e.read(e2e.raw("POST", "/orders", token, e2e.tenant("alpha"), body(), key), 201);
    }

    @Test
    void anExhaustedPoolAnswersRetryableOnACatalogRoute() throws Exception {
        var token = e2e.token("staff");
        var held = new java.util.ArrayList<Connection>();
        try {
            for (var i = 0; i < 10; i++) {
                held.add(e2e.applicationDataSource().getConnection());
            }
            var response = e2e.raw("GET", "/catalog/products", token, e2e.tenant("alpha"), null, null);

            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.headers().firstValue("Retry-After")).isPresent();
        } finally {
            for (var connection : held) {
                connection.close();
            }
        }
    }
}
