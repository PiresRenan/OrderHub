package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Why: the connection limits only help when the running application really carries them and a full pool does not
 * take the replica out of service.
 * Covers: the three session time limits on application connections before and after an order, an exhausted pool,
 * and readiness while the pool is exhausted.
 * Prevents: an order restoring a lock wait of zero, and a request waiting for a connection long after a client has
 * given up (#72).
 */
class ProductionLimitsE2ETest {
    private static SeededE2E e2e;

    @BeforeAll static void start() throws Exception { e2e = SeededE2E.start(); }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    @Test
    void everyApplicationConnectionCarriesTheLimitsAlsoAfterAnOrderWasCreated() throws Exception {
        assertThat(limitsOfEveryConnection()).containsOnly(List.of("3s", "10s", "15s"));

        var body = Map.of("customerId", e2e.customer("alpha-linked"), "items", List.of(
                Map.of("variantId", e2e.variant("alpha", "PAPER-A4"), "quantity", 1)));
        e2e.order("customer", "alpha", "limits-" + UUID.randomUUID(), body, 201);

        assertThat(limitsOfEveryConnection()).containsOnly(List.of("3s", "10s", "15s"));
    }

    @Test
    void anExhaustedPoolAnswersInUnderFiveSecondsAndReadinessStaysUp() throws Exception {
        var token = e2e.token("customer");
        var held = new ArrayList<Connection>();
        try {
            var pool = e2e.applicationDataSource();
            for (var i = 0; i < 10; i++) {
                held.add(pool.getConnection());
            }
            var body = Map.of("customerId", e2e.customer("alpha-linked"), "items", List.of(
                    Map.of("variantId", e2e.variant("alpha", "PAPER-A4"), "quantity", 1)));
            var started = System.nanoTime();
            var response = e2e.raw("POST", "/orders", token, e2e.tenant("alpha"), body, "pool-" + UUID.randomUUID());
            var elapsed = Duration.ofNanos(System.nanoTime() - started);

            assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
            assertThat(response.statusCode()).isNotEqualTo(201);
            assertThat(e2e.raw("GET", "/readyz", null, null, null, null).statusCode()).isEqualTo(200);
        } finally {
            for (var connection : held) {
                connection.close();
            }
        }
    }

    private static List<List<String>> limitsOfEveryConnection() throws Exception {
        var seen = new ArrayList<List<String>>();
        var held = new ArrayList<Connection>();
        try {
            for (var i = 0; i < 10; i++) {
                held.add(e2e.applicationDataSource().getConnection());
            }
            for (var connection : held) {
                try (var statement = connection.createStatement();
                        var rows = statement.executeQuery("SELECT current_setting('lock_timeout'), "
                                + "current_setting('statement_timeout'), "
                                + "current_setting('idle_in_transaction_session_timeout')")) {
                    rows.next();
                    seen.add(List.of(rows.getString(1), rows.getString(2), rows.getString(3)));
                }
            }
        } finally {
            for (var connection : held) {
                connection.close();
            }
        }
        return seen;
    }
}
