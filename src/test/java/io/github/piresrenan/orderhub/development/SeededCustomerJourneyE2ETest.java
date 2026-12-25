package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/**
 * Why: the whole journey of OH-046 (#80) must work through the API alone.
 * Scenario: the seeded application over a real socket; no statement writes to the database from the test.
 * Covers: a Staff member with ORDERS_OPERATOR creates a Customer and issues its proof; a person links it, finds the
 * account, reads what may be ordered, orders at the total shown, repeats the request, lists and opens its Orders; the
 * company sees the Order; a second Customer sees nothing of the first.
 * Prevents: a step that only works with a manual write and a Customer that reads another's data.
 */
class SeededCustomerJourneyE2ETest {
    private static SeededE2E e2e;
    private static String alpha;

    @BeforeAll static void start() throws Exception {
        e2e = SeededE2E.start();
        alpha = e2e.tenant("alpha");
    }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    @Test
    void aCustomerIsCreatedLinkedServedAndItsOrderReachesTheCompany() throws Exception {
        var administration = "/administration/tenants/" + alpha;
        enterAsOrdersOperator(administration);

        var customerId = UUID.randomUUID().toString();
        e2e.call("PUT", administration + "/customers/" + customerId, "unbound", null,
                Map.of("reference", "JOURNEY-0001"), 201);
        var proof = e2e.call("POST", administration + "/customers/" + customerId + "/account-link-proofs", "unbound",
                null, SeededE2E.operation(), 200);
        e2e.call("POST", "/tenants/" + alpha + "/customer-account-links", "outsider", null,
                Map.of("credential", proof.get("credential").asString()), 200);

        var accounts = e2e.call("GET", "/storefront/customer-accounts", "outsider", "alpha", null, 200).get("items");
        assertThat(accounts.size()).isEqualTo(1);
        assertThat(accounts.get(0).get("customerId").asString()).isEqualTo(customerId);
        assertThat(accounts.get(0).get("reference").asString()).isEqualTo("JOURNEY-0001");

        var offered = e2e.call("GET", "/storefront/variants?currency=BRL&limit=100&customerId=" + customerId,
                "outsider", "alpha", null, 200).get("items");
        var variant = StreamSupport.stream(offered.spliterator(), false)
                .filter(item -> item.get("available").asBoolean()).findFirst().orElseThrow();
        var total = variant.get("unitPriceMinorUnits").asLong();
        var request = Map.of("customerId", customerId, "currencyCode", "BRL", "expectedTotalMinorUnits", total,
                "items", List.of(Map.of("variantId", variant.get("variantId").asString(), "quantity", 1)));
        var key = "journey-" + UUID.randomUUID();
        var order = e2e.order("outsider", "alpha", key, request, 201);
        var orderId = order.get("id").asString();
        assertThat(order.get("totalMinorUnits").asLong()).isEqualTo(total);
        assertThat(e2e.order("outsider", "alpha", key, request, 201).get("id").asString()).isEqualTo(orderId);

        var mine = e2e.call("GET", "/orders?customerId=" + customerId, "outsider", "alpha", null, 200).get("items");
        assertThat(ids(mine)).containsExactly(orderId);
        var opened = e2e.call("GET", "/orders/" + orderId, "outsider", "alpha", null, 200);
        assertThat(opened.get("totalMinorUnits").asLong()).isEqualTo(total);

        var received = e2e.call("GET", administration + "/orders?limit=100", "unbound", null, null, 200).get("items");
        assertThat(ids(received)).contains(orderId);
        assertThat(e2e.call("GET", administration + "/orders/" + orderId, "unbound", null, null, 200)
                .get("customerId").asString()).isEqualTo(customerId);

        // The second Customer: another person, linked to its own Customer of the same company.
        var second = "alpha-customer-2";
        assertThat(ids(e2e.call("GET", "/storefront/customer-accounts", second, "alpha", null, 200).get("items"),
                "customerId")).doesNotContain(customerId);
        e2e.call("GET", "/storefront/variants?currency=BRL&customerId=" + customerId, second, "alpha", null, 403);
        e2e.call("GET", "/orders?customerId=" + customerId, second, "alpha", null, 403);
        e2e.call("GET", "/orders/" + orderId, second, "alpha", null, 404);
        assertThat(ids(e2e.call("GET", "/orders?customerId=" + e2e.customer("alpha-second"), second, "alpha", null,
                200).get("items"))).doesNotContain(orderId);
    }

    private static List<String> ids(JsonNode items) {
        return ids(items, "id");
    }

    private static List<String> ids(JsonNode items, String field) {
        return StreamSupport.stream(items.spliterator(), false).map(item -> item.get(field).asString()).toList();
    }

    /** Binds the "unbound" identity as a new Staff member whose only role is ORDERS_OPERATOR. */
    private static void enterAsOrdersOperator(String administration) throws Exception {
        var request = new HashMap<String, Object>(SeededE2E.operation());
        request.put("departmentId", operations(administration + "/workforce/departments"));
        request.put("positionId", operations(administration + "/workforce/positions"));
        request.put("initialRoleCode", "ORDERS_OPERATOR");
        var issued = e2e.call("POST", administration + "/staff-provisioning", "staff", null, request, 200);
        e2e.call("POST", "/identity/bootstrap/staff", "unbound", null,
                Map.of("credential", issued.get("credential").asString()), 200);
    }

    private static String operations(String catalog) throws Exception {
        return SeededE2E.find(e2e.call("GET", catalog, "staff", null, null, 200).get("items"), "code", "OPERATIONS_V1")
                .get("id").asString();
    }
}
