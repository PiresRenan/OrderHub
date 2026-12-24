package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/**
 * Why: a Customer must find past Orders and the company what it received (OH-046, #80).
 * Scenario: the seeded application over a real socket, with extra synthetic Orders sharing dates.
 * Covers: both lists and the received view, cursors over equal dates, two Customers of one person, Customer and
 * Tenant isolation, the refusals, no-store and a statement count that does not grow with the rows.
 * Prevents: a cursor that skips or repeats and an Order shown to someone else.
 */
class SeededOrderListsE2ETest {
    private static SeededE2E e2e;
    private static String alpha;
    private static String customer;
    private static String received;
    private static String large;

    @BeforeAll static void start() throws Exception {
        e2e = SeededE2E.start();
        alpha = e2e.tenant("alpha");
        customer = e2e.customer("alpha-linked");
        received = "/administration/tenants/" + alpha + "/orders";
        // 120 Orders, four to each date, and one of them with 100 items.
        for (var index = 0; index < 120; index++) {
            var id = UUID.randomUUID();
            e2e.jdbc.update("INSERT INTO orders.orders (tenant_id, id, customer_id, status, created_at, currency_code, "
                    + "total_minor_units) VALUES (?::uuid, ?, ?::uuid, 'CREATED', "
                    + "TIMESTAMPTZ '2026-01-01 00:00:00+00' + ? * INTERVAL '1 second', 'BRL', 1)",
                    alpha, id, customer, index / 4);
            for (var line = 0; line < (index == 0 ? 100 : 1); line++) {
                e2e.jdbc.update("INSERT INTO orders.order_items (tenant_id, order_id, line_number, variant_id, "
                        + "quantity, unit_price_minor_units) VALUES (?::uuid, ?, ?, ?, 1, 1)",
                        alpha, id, line, UUID.randomUUID());
            }
            if (index == 0) {
                large = id.toString();
            }
        }
    }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    @Test
    void theCursorWalksEveryOrderOnceNewestFirstAlsoOverEqualDates() throws Exception {
        assertThat(walk(customerList(customer, "&limit=7"), "customer", "alpha"))
                .containsExactlyElementsOf(ids("customer_id = '" + customer + "'"));
        assertThat(walk(received + "?limit=7", "staff", null)).containsExactlyElementsOf(ids("TRUE"));
        var first = e2e.call("GET", customerList(customer, ""), "customer", "alpha", null, 200);
        assertThat(first.get("items").size()).isEqualTo(50);
        var summary = first.get("items").get(0);
        assertThat(summary.propertyNames()).containsExactlyInAnyOrder("id", "status", "createdAt", "currencyCode",
                "totalMinorUnits");
    }

    @Test
    void ordersOfAnotherCustomerOrTenantNeverAppearAlsoForTwoCustomersOfOnePerson() throws Exception {
        var second = UUID.randomUUID();
        e2e.jdbc.update("INSERT INTO customers.customer_profiles (tenant_id, customer_id) VALUES (?::uuid, ?)", alpha,
                second);
        var proof = e2e.call("POST", "/administration/tenants/" + alpha + "/customers/" + second
                + "/account-link-proofs", "staff", null, SeededE2E.operation(), 200);
        e2e.call("POST", "/tenants/" + alpha + "/customer-account-links", "customer", null,
                Map.of("credential", proof.get("credential").asString()), 200);

        var empty = e2e.call("GET", customerList(second.toString(), ""), "customer", "alpha", null, 200);
        assertThat(empty.get("items").size()).isZero();
        assertThat(empty.get("nextBeforeId").isNull()).isTrue();

        // Cursors that are not Orders of the listed scope reveal nothing.
        var foreignCustomer = ids("customer_id <> '" + customer + "'").getFirst();
        var foreignTenant = e2e.seededOrder("beta-full-backorder").get("orderId").asString();
        for (var cursor : List.of(foreignCustomer, foreignTenant, UUID.randomUUID().toString())) {
            var page = e2e.call("GET", customerList(customer, "&beforeId=" + cursor), "customer", "alpha", null, 200);
            assertThat(page.get("items").size()).isZero();
            assertThat(page.get("nextBeforeId").isNull()).isTrue();
        }
        assertThat(e2e.call("GET", received + "?beforeId=" + foreignTenant, "staff", null, null, 200).get("items")
                .size()).isZero();
        assertThat(walk(received + "?limit=100", "staff", null)).contains(foreignCustomer).doesNotContain(foreignTenant);
        assertThat(walk(customerList(customer, "&limit=100"), "customer", "alpha"))
                .doesNotContain(foreignCustomer, foreignTenant);
    }

    @Test
    void anAbsentAndAForeignCustomerAreTheSameRefusalAndAnInvalidPageIsRejected() throws Exception {
        var foreign = get(customerList(e2e.customer("alpha-second"), ""), "customer", "alpha", 403);
        var absent = get(customerList(UUID.randomUUID().toString(), ""), "customer", "alpha", 403);
        assertThat(foreign.body()).isEqualTo(absent.body()).contains("CUSTOMER_ORDER_ACCESS_DENIED");
        get(customerList(customer, ""), "staff", "alpha", 403);
        for (var limit : List.of("0", "101")) {
            get(customerList(customer, "&limit=" + limit), "customer", "alpha", 400);
            get(received + "?limit=" + limit, "staff", null, 400);
        }
        get("/orders", "customer", "alpha", 400);
    }

    @Test
    void theCompanyReadsWhatItReceivedAndEveryRefusalIsTheSame() throws Exception {
        var single = e2e.seededOrder("alpha-single-item").get("orderId").asString();
        var view = e2e.call("GET", received + "/" + single, "staff", null, null, 200);
        assertThat(view.get("customerId").asString()).isEqualTo(customer);
        assertThat(view.get("items").size()).isEqualTo(1);
        var item = e2e.call("GET", received, "staff", null, null, 200).get("items").get(0);
        assertThat(item.get("customerId").asString()).isNotBlank();

        var refused = get(received, "alpha-member-no-role", null, 403).body();
        assertThat(refused).contains("identity-lifecycle-unavailable");
        for (var path : List.of(received + "/" + single, received + "/" + UUID.randomUUID())) {
            assertThat(get(path, "alpha-member-no-role", null, 403).body()).isEqualTo(refused);
            assertThat(get(path, "customer", null, 403).body()).isEqualTo(refused);
            assertThat(get(path, "beta-admin", null, 403).body()).isEqualTo(refused);
        }
        assertThat(get("/administration/tenants/" + UUID.randomUUID() + "/orders", "staff", null, 403).body())
                .isEqualTo(refused);

        var missing = get(received + "/" + UUID.randomUUID(), "staff", null, 404).body();
        assertThat(missing).contains("order-not-found");
        var otherTenant = e2e.seededOrder("beta-full-backorder").get("orderId").asString();
        assertThat(get(received + "/" + otherTenant, "staff", null, 404).body()).isEqualTo(missing);
    }

    @Test
    void everyReadIsNoStoreAndCostsTheSameForOneRowAndForAHundred() throws Exception {
        var single = e2e.seededOrder("alpha-single-item").get("orderId").asString();
        var customerOne = measure(customerList(customer, "&limit=1"), "customer", "alpha");
        var customerMany = measure(customerList(customer, "&limit=100"), "customer", "alpha");
        var cursor = "&beforeId=" + ids("customer_id = '" + customer + "'").get(3);
        var customerNext = measure(customerList(customer, "&limit=100" + cursor), "customer", "alpha");
        var listOne = measure(received + "?limit=1", "staff", null);
        var listMany = measure(received + "?limit=100", "staff", null);
        var viewOne = measure(received + "/" + single, "staff", null);
        var viewMany = measure(received + "/" + large, "staff", null);
        System.out.println("STATEMENTS ordersList=" + customerOne + "/" + customerMany + "/" + customerNext
                + " ordersListReceived=" + listOne + "/" + listMany + " ordersViewReceived=" + viewOne + "/" + viewMany);
        assertThat(customerMany).isEqualTo(customerOne).isEqualTo(customerNext);
        assertThat(listMany).isEqualTo(listOne);
        assertThat(viewMany).isEqualTo(viewOne);
    }

    private static long measure(String path, String persona, String tenantKey) throws Exception {
        var token = e2e.token(persona);
        var tenant = tenantKey == null ? null : e2e.tenant(tenantKey);
        var before = e2e.statements();
        var response = e2e.raw("GET", path, token, tenant, null, null);
        var after = e2e.statements();
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        return after - before;
    }

    private static HttpResponse<String> get(String path, String persona, String tenantKey, int status) throws Exception {
        var response = e2e.raw("GET", path, e2e.token(persona), tenantKey == null ? null : e2e.tenant(tenantKey), null,
                null);
        assertThat(response.statusCode()).as("%s %s", persona, path).isEqualTo(status);
        return response;
    }

    private static String customerList(String customerId, String rest) {
        return "/orders?customerId=" + customerId + rest;
    }

    private static List<String> walk(String path, String persona, String tenantKey) throws Exception {
        var ids = new ArrayList<String>();
        JsonNode page = e2e.call("GET", path, persona, tenantKey, null, 200);
        while (true) {
            StreamSupport.stream(page.get("items").spliterator(), false)
                    .forEach(item -> ids.add(item.get("id").asString()));
            if (page.get("nextBeforeId").isNull()) {
                return ids;
            }
            page = e2e.call("GET", path + "&beforeId=" + page.get("nextBeforeId").asString(), persona, tenantKey, null,
                    200);
        }
    }

    private static List<String> ids(String condition) {
        return e2e.jdbc.queryForList("SELECT id::text FROM orders.orders WHERE tenant_id = ?::uuid AND " + condition
                + " ORDER BY created_at DESC, id DESC", String.class, alpha);
    }
}
