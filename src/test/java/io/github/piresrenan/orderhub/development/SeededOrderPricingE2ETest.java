package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/**
 * Why: a purchase must keep what was agreed (OH-046, #80).
 * Scenario: the seeded application over a real socket; each test prices in its own currency.
 * Covers: frozen unit prices and total, the date, the three price refusals and that they leave nothing behind, both
 * or neither field, replay after a price change and the unchanged unpriced Order.
 * Prevents: an Order accepted at a total the Customer did not see, and a refusal that burns the idempotency key.
 */
class SeededOrderPricingE2ETest {
    private static final long MAXIMUM = 9_007_199_254_740_991L;
    private static SeededE2E e2e;

    @BeforeAll static void start() throws Exception { e2e = SeededE2E.start(); }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    @Test
    void aPricedOrderStoresItsPriceAndReplaysItAfterThePriceChanges() throws Exception {
        price("PAPER-A4", "CHF", 0, 250);
        price("PAPER-LETTER", "CHF", 0, 100);
        var body = priced("CHF", 600, line("PAPER-A4", 2), line("PAPER-LETTER", 1));
        var key = key();

        var created = order(key, body, 201);

        assertThat(created.get("currencyCode").asString()).isEqualTo("CHF");
        assertThat(created.get("totalMinorUnits").asLong()).isEqualTo(600);
        assertThat(created.get("createdAt").asString()).isNotBlank();
        assertThat(created.get("items").get(0).get("unitPriceMinorUnits").asLong()).isEqualTo(250);
        assertThat(created.get("items").get(1).get("unitPriceMinorUnits").asLong()).isEqualTo(100);

        price("PAPER-A4", "CHF", 1, 999);

        assertThat(order(key, body, 201)).isEqualTo(created);
        var read = e2e.call("GET", "/orders/" + created.get("id").asString(), "customer", "alpha", null, 200);
        for (var field : List.of("createdAt", "currencyCode", "totalMinorUnits")) {
            assertThat(read.get(field)).as(field).isEqualTo(created.get(field));
        }
        assertThat(read.get("items")).isEqualTo(created.get("items"));
    }

    @Test
    void aChangedOrMissingPriceRefusesTheOrderStoresNothingAndKeepsTheKey() throws Exception {
        price("PAPER-A4", "SEK", 0, 100);
        var shown = priced("SEK", 100, line("PAPER-A4", 1));
        price("PAPER-A4", "SEK", 1, 120);
        var before = stored();
        var key = key();

        assertThat(order(key, shown, 409).get("code").asString()).isEqualTo("ORDER_TOTAL_CHANGED");
        assertThat(order(key, priced("GBP", 100, line("PAPER-A4", 1)), 409).get("code").asString())
                .isEqualTo("PRICE_UNAVAILABLE");
        assertThat(order(key, priced("SEK", 220, line("PAPER-A4", 1), line("PAPER-LETTER", 1)), 409).get("code")
                .asString()).isEqualTo("PRICE_UNAVAILABLE");
        assertThat(stored()).isEqualTo(before);

        assertThat(order(key, priced("SEK", 120, line("PAPER-A4", 1)), 201).get("totalMinorUnits").asLong())
                .isEqualTo(120);
        // The same key without the price is another request.
        assertThat(order(key, unpriced(line("PAPER-A4", 1)), 422).get("code").asString())
                .isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void theTotalIsAcceptedAtTheExactJsonLimitAndRefusedAboveIt() throws Exception {
        price("PAPER-A4", "NOK", 0, MAXIMUM - 1);
        price("PAPER-LETTER", "NOK", 0, 1);
        var atLimit = order(key(), priced("NOK", MAXIMUM, line("PAPER-A4", 1), line("PAPER-LETTER", 1)), 201);
        assertThat(atLimit.get("totalMinorUnits").asLong()).isEqualTo(MAXIMUM);

        var before = stored();
        assertThat(order(key(), priced("NOK", MAXIMUM, line("PAPER-A4", 1), line("PAPER-LETTER", 2)), 422)
                .get("code").asString()).isEqualTo("ORDER_TOTAL_TOO_LARGE");
        // A product that would overflow a 64-bit integer is refused the same way.
        assertThat(order(key(), priced("NOK", 1, line("PAPER-A4", Integer.MAX_VALUE)), 422).get("code").asString())
                .isEqualTo("ORDER_TOTAL_TOO_LARGE");
        assertThat(stored()).isEqualTo(before);
    }

    @Test
    void theTwoPriceFieldsComeTogetherAndWithoutThemTheOrderHasNoPrice() throws Exception {
        var items = List.of(line("PAPER-A4", 1));
        var customer = e2e.customer("alpha-linked");
        for (var body : List.of(
                Map.of("customerId", customer, "items", items, "currencyCode", "CHF"),
                Map.of("customerId", customer, "items", items, "expectedTotalMinorUnits", 1),
                Map.of("customerId", customer, "items", items, "currencyCode", "chf", "expectedTotalMinorUnits", 1),
                Map.of("customerId", customer, "items", items, "currencyCode", "CHF", "expectedTotalMinorUnits", 1.5),
                Map.of("customerId", customer, "items", items, "currencyCode", "CHF", "expectedTotalMinorUnits", -1))) {
            assertThat(order(key(), body, 400).get("code").asString()).isEqualTo("REQUEST_VALIDATION_FAILED");
        }

        var created = order(key(), unpriced(line("PAPER-A4", 1)), 201);

        var read = e2e.call("GET", "/orders/" + created.get("id").asString(), "customer", "alpha", null, 200);
        for (var order : List.of(created, read)) {
            assertThat(order.get("createdAt").asString()).isNotBlank();
            assertThat(order.get("currencyCode").isNull()).isTrue();
            assertThat(order.get("totalMinorUnits").isNull()).isTrue();
            assertThat(order.get("items").get(0).get("unitPriceMinorUnits").isNull()).isTrue();
        }
    }

    @Test
    void thePriceAddsAFixedNumberOfStatementsWhateverTheLines() throws Exception {
        price("PAPER-A4", "DKK", 0, 1);
        price("PAPER-LETTER", "DKK", 0, 1);
        var one = measure(unpriced(line("PAPER-A4", 1)));
        var two = measure(unpriced(line("PAPER-A4", 1), line("PAPER-LETTER", 1)));
        var pricedOne = measure(priced("DKK", 1, line("PAPER-A4", 1)));
        var pricedTwo = measure(priced("DKK", 2, line("PAPER-A4", 1), line("PAPER-LETTER", 1)));
        System.out.println("STATEMENTS ordersCreate unpriced1=" + one + " unpriced2=" + two
                + " priced1=" + pricedOne + " priced2=" + pricedTwo);
        assertThat(pricedOne - one).isEqualTo(1);
        assertThat(pricedTwo - two).isEqualTo(1);
    }

    private static long measure(Object body) throws Exception {
        var token = e2e.token("customer");
        var before = e2e.statements();
        var response = e2e.raw("POST", "/orders", token, e2e.tenant("alpha"), body, key());
        var after = e2e.statements();
        assertThat(response.statusCode()).isEqualTo(201);
        return after - before;
    }

    private static List<Integer> stored() {
        var tenant = UUID.fromString(e2e.tenant("alpha"));
        var counts = new ArrayList<Integer>();
        for (var sql : List.of("SELECT count(*) FROM orders.orders WHERE tenant_id = ?",
                "SELECT count(*) FROM orders.order_items WHERE tenant_id = ?",
                "SELECT count(*) FROM orders.order_request_idempotency WHERE tenant_id = ?",
                "SELECT count(*) FROM inventory.inventory_commitments WHERE tenant_id = ?")) {
            counts.add(e2e.jdbc.queryForObject(sql, Integer.class, tenant));
        }
        return counts;
    }

    private static void price(String sku, String currency, long revision, long minorUnits) throws Exception {
        e2e.call("PUT", "/catalog/variants/" + e2e.variant("alpha", sku) + "/prices/" + currency, "staff", "alpha",
                Map.of("expectedRevision", revision, "minorUnits", minorUnits), 200);
    }

    private static Map<String, Object> line(String sku, int quantity) {
        return Map.of("variantId", e2e.variant("alpha", sku), "quantity", quantity);
    }

    @SafeVarargs
    private static Map<String, Object> unpriced(Map<String, Object>... lines) {
        return Map.of("customerId", e2e.customer("alpha-linked"), "items", List.of(lines));
    }

    @SafeVarargs
    private static Map<String, Object> priced(String currency, long total, Map<String, Object>... lines) {
        return Map.of("customerId", e2e.customer("alpha-linked"), "items", List.of(lines),
                "currencyCode", currency, "expectedTotalMinorUnits", total);
    }

    private static String key() {
        return "price-" + UUID.randomUUID();
    }

    private static JsonNode order(String key, Object body, int status) throws Exception {
        return e2e.order("customer", "alpha", key, body, status);
    }
}
