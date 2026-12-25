package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Why: a connection can be refused at any step of a request, not only at the first one.
 * Covers: one valid request per controller, repeated with the first, second, third and later connection of the request
 * thread refused, until the request ends without reaching the refused one; then the same request again.
 * Prevents: a step that drops the cause of a failure and answers {@code 500}, or turns it into a denial (#72).
 */
class TransientFailureByStepE2ETest {
    private static final int MAXIMUM_STEPS = 60;

    private static SeededE2E e2e;

    @BeforeAll static void start() throws Exception { e2e = SeededE2E.start(FaultingDataSource.class); }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    /** A request that can be sent again unchanged. */
    private record Request(String method, String path, String token, String tenantId, Object body, String key) {
    }

    private interface Preparation {
        Request prepare() throws Exception;
    }

    @Test
    void inventoryPosition() throws Exception {
        repeatable(200, () -> as("staff", "alpha", "GET",
                "/inventory/positions/" + e2e.variant("alpha", "PAPER-A4"), null));
    }

    @Test
    void inventoryReceipt() throws Exception {
        repeatable(201, () -> as("staff", "alpha", "POST", "/inventory/receipts", Map.of("operationId",
                UUID.randomUUID(), "variantId", e2e.variant("alpha", "PAPER-LETTER"), "quantity", 1, "reason", "STEP")));
    }

    @Test
    void inventoryAdjustment() throws Exception {
        repeatable(201, () -> as("staff", "alpha", "POST", "/inventory/adjustments", Map.of("operationId",
                UUID.randomUUID(), "variantId", e2e.variant("alpha", "PAPER-LETTER"), "delta", 1, "reason", "STEP")));
    }

    @Test
    void orderCreation() throws Exception {
        repeatable(201, () -> new Request("POST", "/orders", e2e.token("customer"), e2e.tenant("alpha"),
                Map.of("customerId", e2e.customer("alpha-linked"), "items", List.of(
                        Map.of("variantId", e2e.variant("alpha", "PAPER-A4"), "quantity", 1))),
                "step-" + UUID.randomUUID()));
    }

    @Test
    void orderReading() throws Exception {
        repeatable(200, () -> as("customer", "alpha", "GET",
                "/orders/" + e2e.seededOrder("alpha-single-item").get("orderId").asString(), null));
    }

    @Test
    void storefrontAccountListing() throws Exception {
        repeatable(200, () -> as("customer", "alpha", "GET", "/storefront/customer-accounts", null));
    }

    @Test
    void storefrontVariantListing() throws Exception {
        repeatable(200, () -> as("customer", "alpha", "GET", "/storefront/variants?currency=BRL&customerId="
                + e2e.customer("alpha-linked"), null));
    }

    @Test
    void customerListing() throws Exception {
        repeatable(200, () -> as("staff", null, "GET",
                "/administration/tenants/" + e2e.tenant("alpha") + "/customers", null));
    }

    @Test
    void customerReading() throws Exception {
        repeatable(200, () -> as("staff", null, "GET", "/administration/tenants/" + e2e.tenant("alpha")
                + "/customers/" + e2e.customer("alpha-linked"), null));
    }

    @Test
    void orderListing() throws Exception {
        repeatable(200, () -> as("customer", "alpha", "GET",
                "/orders?customerId=" + e2e.customer("alpha-linked"), null));
    }

    @Test
    void receivedOrderListing() throws Exception {
        repeatable(200, () -> as("staff", null, "GET",
                "/administration/tenants/" + e2e.tenant("alpha") + "/orders", null));
    }

    @Test
    void receivedOrderReading() throws Exception {
        repeatable(200, () -> as("staff", null, "GET", "/administration/tenants/" + e2e.tenant("alpha") + "/orders/"
                + e2e.seededOrder("alpha-single-item").get("orderId").asString(), null));
    }

    @Test
    void productReading() throws Exception {
        repeatable(200, () -> as("staff", "alpha", "GET",
                "/catalog/products/" + e2e.product("alpha", "paper-ream"), null));
    }

    @Test
    void productListing() throws Exception {
        repeatable(200, () -> as("staff", "alpha", "GET", "/catalog/products", null));
    }

    @Test
    void categoryCreation() throws Exception {
        repeatable(201, () -> {
            var id = UUID.randomUUID();
            return as("staff", "alpha", "POST", "/catalog/categories",
                    Map.of("id", id, "name", "Step " + id, "slug", "step-" + id));
        });
    }

    @Test
    void organizationListing() throws Exception {
        repeatable(200, () -> as("platform", null, "GET", "/platform/organizations", null));
    }

    @Test
    void tenantCreation() throws Exception {
        repeatable(201, () -> as("platform", null, "POST", "/platform/tenants",
                Map.of("name", "Step " + UUID.randomUUID())));
    }

    @Test
    void organizationTenantListing() throws Exception {
        repeatable(200, () -> as("org-viewer", null, "GET",
                "/organizations/" + e2e.organization("north") + "/tenants", null));
    }

    @Test
    void tenantDiscovery() throws Exception {
        repeatable(200, () -> as("multi-tenant-staff", null, "GET", "/tenants", null));
    }

    @Test
    void membershipSuspension() throws Exception {
        var target = "/administration/tenants/" + e2e.tenant("alpha") + "/memberships/"
                + e2e.user("alpha-member-no-role");
        repeatable(200, () -> {
            e2e.call("POST", target + "/recover", "staff", null, null, 200);
            return as("staff", null, "POST", target + "/suspend", null);
        });
    }

    @Test
    void staffInvitation() throws Exception {
        repeatable(200, () -> as("staff", null, "POST",
                "/administration/tenants/" + e2e.tenant("alpha") + "/staff-provisioning", staffRequest()));
    }

    @Test
    void customerAccountProofIssuance() throws Exception {
        repeatable(200, () -> as("staff", null, "POST", proofPath("alpha-unlinked"), SeededE2E.operation()));
    }

    @Test
    void customerAccountLink() throws Exception {
        var proof = e2e.call("POST", proofPath("alpha-unlinked"), "staff", null, SeededE2E.operation(), 200);
        consumedOnce(200, as("outsider", null, "POST",
                "/tenants/" + e2e.tenant("alpha") + "/customer-account-links",
                Map.of("credential", proof.get("credential").asString())));
    }

    @Test
    void staffBootstrap() throws Exception {
        var issued = e2e.call("POST", "/administration/tenants/" + e2e.tenant("alpha") + "/staff-provisioning",
                "staff", null, staffRequest(), 200);
        consumedOnce(200, as("unbound", null, "POST", "/identity/bootstrap/staff",
                Map.of("credential", issued.get("credential").asString())));
    }

    private static Map<String, Object> staffRequest() {
        var request = new HashMap<String, Object>(SeededE2E.operation());
        request.put("departmentId", e2e.placement("alpha").get("departmentId").asString());
        request.put("positionId", e2e.placement("alpha").get("positionId").asString());
        return request;
    }

    private static String proofPath(String customerKey) {
        return "/administration/tenants/" + e2e.tenant("alpha") + "/customers/" + e2e.customer(customerKey)
                + "/account-link-proofs";
    }

    private static Request as(String persona, String tenantKey, String method, String path, Object body)
            throws Exception {
        return new Request(method, path, e2e.token(persona), tenantKey == null ? null : e2e.tenant(tenantKey), body,
                null);
    }

    private static HttpResponse<String> send(Request request) throws Exception {
        return e2e.raw(request.method(), request.path(), request.token(), request.tenantId(), request.body(),
                request.key());
    }

    /** Each step gets a new request; after a refused connection that same request must succeed. */
    private static void repeatable(int expected, Preparation preparation) throws Exception {
        walk(expected, preparation::prepare, true);
    }

    /** A one-time proof: the refused attempts write nothing, so the last, unharmed attempt is the repeat. */
    private static void consumedOnce(int expected, Request request) throws Exception {
        walk(expected, () -> request, false);
    }

    private static void walk(int expected, Preparation preparation, boolean repeatEachStep) throws Exception {
        var violations = new ArrayList<String>();
        for (var step = 1; step <= MAXIMUM_STEPS; step++) {
            var request = preparation.prepare();
            FaultingDataSource.arm(step);
            HttpResponse<String> response;
            FaultingDataSource.Outcome outcome;
            try {
                response = send(request);
            } finally {
                outcome = FaultingDataSource.disarm();
            }
            var where = request.method() + " " + request.path() + " connection " + step + ": ";
            if (!outcome.fired()) {
                assertThat(response.statusCode()).as(where + "without a fault").isEqualTo(expected);
                assertThat(violations).isEmpty();
                assertThat(step).as("the request asks for a connection").isGreaterThan(1);
                return;
            }
            if (outcome.afterWrite()) {
                if (response.statusCode() == 503) {
                    violations.add(where + "503 after a durable write");
                }
            } else if (!retryable(response)) {
                violations.add(where + response.statusCode() + " Retry-After="
                        + response.headers().firstValue("Retry-After").orElse("none") + " " + response.body());
            }
            if (repeatEachStep) {
                var repeated = send(request).statusCode();
                if (repeated != expected) {
                    violations.add(where + "repeat answered " + repeated);
                }
            }
        }
        throw new AssertionError("The request did not end within " + MAXIMUM_STEPS + " connections: " + violations);
    }

    private static boolean retryable(HttpResponse<String> response) {
        return response.statusCode() == 503 && response.headers().firstValue("Retry-After").isPresent()
                && (response.body().contains("\"code\":\"TEMPORARILY_UNAVAILABLE\"")
                        // The first connection belongs to authentication, which has its own catalog code.
                        || response.body().contains("\"code\":\"authentication-unavailable\""));
    }
}
