package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/**
 * Why: a Customer must see what it may order, with the price and whether it is there, before ordering (OH-046, #80).
 * Scenario: the seeded application over a real socket, with synthetic Products in every state.
 * Covers: the caller's accounts, what the catalog shows and hides, the refusals, the cursor, the agreement between
 * {@code available} and an Order of one unit, and a statement count that does not grow with the page.
 * Prevents: an archived or unpriced Variant offered for sale, another Customer's catalog access and stock figures.
 */
class SeededStorefrontE2ETest {
    private static final String ACCOUNTS = "/storefront/customer-accounts";

    private static SeededE2E e2e;
    private static String alpha;
    private static String customer;

    @BeforeAll static void start() throws Exception {
        e2e = SeededE2E.start();
        alpha = e2e.tenant("alpha");
        customer = e2e.customer("alpha-linked");
    }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    @Test
    void theCallerSeesOnlyItsOwnAccountsInTheTenant() throws Exception {
        var response = get("/storefront/customer-accounts", "customer", "alpha", 200);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        var items = e2e.read(response, 200).get("items");
        assertThat(items.size()).isEqualTo(1);
        assertThat(items.get(0).propertyNames()).containsExactlyInAnyOrder("customerId", "reference");
        assertThat(items.get(0).get("customerId").asString()).isEqualTo(customer);
        assertThat(items.get(0).get("reference").asString()).isNotBlank();

        assertThat(e2e.call("GET", ACCOUNTS, "staff", "alpha", null, 200).get("items").size()).isZero();
        get(ACCOUNTS, "beta-customer", "alpha", 403);
    }

    @Test
    void onlyActiveVariantsOfActiveProductsWithAPriceInTheCurrencyAreOffered() throws Exception {
        var offered = variant(product("ACTIVE"), "ACTIVE", "BRL", 700);
        position(offered, 10, 0, 0);
        var hidden = List.of(
                variant(product("ARCHIVED"), "ACTIVE", "BRL", 1),
                variant(product("DRAFT"), "ACTIVE", "BRL", 1),
                variant(product("ACTIVE"), "INACTIVE", "BRL", 1),
                variant(product("ACTIVE"), "ARCHIVED", "BRL", 1),
                variant(product("ACTIVE"), "DRAFT", "BRL", 1),
                variant(product("ACTIVE"), "ACTIVE", "USD", 1),
                variant(product("ACTIVE"), "ACTIVE", null, 0));

        var items = walk("BRL", 7);
        // One request by its literal path, besides the walk.
        e2e.call("GET", "/storefront/variants?currency=BRL&customerId=" + customer, "customer", "alpha", null, 200);

        assertThat(items).doesNotContainKeys(hidden.toArray(String[]::new));
        var item = items.get(offered);
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("variantId", "productId", "sku", "productName",
                "variantName", "unitPriceMinorUnits", "currencyCode", "available");
        assertThat(item.get("unitPriceMinorUnits").asLong()).isEqualTo(700);
        assertThat(item.get("currencyCode").asString()).isEqualTo("BRL");
        assertThat(item.get("available").asBoolean()).isTrue();
        assertThat(item.get("productName").asString()).isEqualTo("Synthetic product");
        assertThat(item.get("variantName").asString()).isEqualTo("Synthetic variant");
        assertThat(get(path(customer, "BRL", ""), "customer", "alpha", 200).headers().firstValue("Cache-Control"))
                .contains("no-store");
    }

    @Test
    void aVariantWithoutANameIsOfferedWithANullName() throws Exception {
        // Why: the display name of a Variant is optional, so the Customer is offered Variants that have none.
        // Covers: an ACTIVE Variant with a price and without a name; SeededE2E compares the answer with the contract.
        // Prevents: a contract that promises a name the server does not have (#41).
        var unnamed = variant(product("ACTIVE"), null, "ACTIVE", "BRL", 900);

        var item = walk("BRL", 50).get(unnamed);

        assertThat(item.get("variantName").isNull()).isTrue();
        assertThat(item.get("productName").asString()).isEqualTo("Synthetic product");
        assertThat(item.get("sku").asString()).isEqualTo("SYN-" + unnamed);
    }

    @Test
    void aWindowWithNothingToShowStillAdvancesTheCursor() throws Exception {
        variant(product("ACTIVE"), "ACTIVE", "EUR", 5);
        var page = e2e.call("GET", path(customer, "CHF", "&limit=1"), "customer", "alpha", null, 200);
        assertThat(page.get("items").size()).isZero();
        assertThat(page.get("nextAfterId").isNull()).isFalse();
        assertThat(walk("CHF", 3)).isEmpty();
    }

    @Test
    void anAbsentAForeignAndAnotherTenantsCustomerAreTheSameRefusal() throws Exception {
        var absent = get(path(UUID.randomUUID().toString(), "BRL", ""), "customer", "alpha", 403).body();
        assertThat(absent).contains("CUSTOMER_CATALOG_ACCESS_DENIED");
        assertThat(get(path(e2e.customer("alpha-second"), "BRL", ""), "customer", "alpha", 403).body())
                .isEqualTo(absent);
        assertThat(get(path(e2e.customer("beta-linked"), "BRL", ""), "customer", "alpha", 403).body())
                .isEqualTo(absent);
        assertThat(get(path(customer, "BRL", ""), "staff", "alpha", 403).body()).isEqualTo(absent);
    }

    @Test
    void aMisspelledCurrencyOrPageSizeIsRejected() throws Exception {
        for (var query : List.of(path(customer, "brl", ""), path(customer, "REAL", ""), path(customer, "", ""),
                path(customer, "BRL", "&limit=0"), path(customer, "BRL", "&limit=101"),
                path(customer, "BRL", "&afterId=not-a-uuid"), "/storefront/variants?currency=BRL")) {
            get(query, "customer", "alpha", 400);
        }
    }

    @Test
    void aSuspendedMembershipOrTenantReadsNothing() throws Exception {
        var user = e2e.user("customer");
        var membership = "UPDATE users.tenant_memberships SET status = ? WHERE tenant_id = ?::uuid "
                + "AND user_id = ?::uuid";
        e2e.jdbc.update(membership, "SUSPENDED", alpha, user);
        try {
            get(ACCOUNTS, "customer", "alpha", 403);
            get(path(customer, "BRL", ""), "customer", "alpha", 403);
        } finally {
            e2e.jdbc.update(membership, "ACTIVE", alpha, user);
        }
        e2e.call("PUT", "/platform/tenants/" + alpha + "/suspension", "platform", null, null, 204);
        try {
            get(ACCOUNTS, "customer", "alpha", 403);
            get(path(customer, "BRL", ""), "customer", "alpha", 403);
        } finally {
            e2e.call("DELETE", "/platform/tenants/" + alpha + "/suspension", "platform", null, null, 204);
        }
    }

    @Test
    void availableSaysWhatAnOrderOfOneUnitWouldDoUnderEveryPolicy() throws Exception {
        var original = e2e.jdbc.queryForObject("SELECT policy FROM inventory.tenant_policies WHERE tenant_id = ?::uuid",
                String.class, alpha);
        // on hand, committed, safety stock; null means no position at all.
        var positions = new long[][] {null, {1, 0, 0}, {0, 0, 0}, {5, 5, 0}, {5, 3, 2}, {6, 3, 2}, {1, 0, 3}};
        try {
            for (var policy : new String[] {"DENY", "ALLOW_BACKORDER", null}) {
                e2e.jdbc.update("DELETE FROM inventory.tenant_policies WHERE tenant_id = ?::uuid", alpha);
                if (policy != null) {
                    e2e.jdbc.update("INSERT INTO inventory.tenant_policies (tenant_id, policy) VALUES (?::uuid, ?)",
                            alpha, policy);
                }
                var variants = new ArrayList<String>();
                for (var position : positions) {
                    var id = variant(product("ACTIVE"), "ACTIVE", "BRL", 1);
                    if (position != null) {
                        position(id, position[0], position[1], position[2]);
                    }
                    variants.add(id);
                }
                var listed = walk("BRL", 100);
                var available = new ArrayList<Boolean>();
                for (var id : variants) {
                    var orderable = listed.get(id).get("available").asBoolean();
                    available.add(orderable);
                    var order = e2e.raw("POST", "/orders", e2e.token("customer"), alpha,
                            Map.of("customerId", customer, "items", List.of(Map.of("variantId", id, "quantity", 1))),
                            "storefront-" + UUID.randomUUID());
                    assertThat(order.statusCode()).as("policy %s, Variant %s", policy, variants.indexOf(id))
                            .isEqualTo(orderable ? 201 : 409);
                }
                var expected = policy == null ? List.of(false, false, false, false, false, false, false)
                        : policy.equals("DENY") ? List.of(false, true, false, false, false, true, false)
                        : List.of(false, true, true, true, true, true, true);
                assertThat(available).as("policy %s", policy).isEqualTo(expected);
            }
        } finally {
            e2e.jdbc.update("DELETE FROM inventory.tenant_policies WHERE tenant_id = ?::uuid", alpha);
            e2e.jdbc.update("INSERT INTO inventory.tenant_policies (tenant_id, policy) VALUES (?::uuid, ?)", alpha,
                    original);
        }
    }

    @Test
    void aPageCostsTheSameStatementsForOneVariantAndForAHundred() throws Exception {
        var product = product("ACTIVE");
        for (var index = 0; index < 101; index++) {
            position(variant(product, "ACTIVE", "JPY", 9), 3, 0, 0);
        }
        var authenticationAndOne = statements(ACCOUNTS, 1);
        var one = statements(path(customer, "JPY", "&limit=1"), -1);
        var hundred = statements(path(customer, "JPY", "&limit=100"), -1);
        System.out.println("STATEMENTS storefrontCustomerAccounts=" + authenticationAndOne + " storefrontVariants="
                + one + "/" + hundred);

        assertThat(hundred).isEqualTo(one);
        // The accounts read is one statement of its own; the rest of its count is authentication.
        assertThat(hundred - (authenticationAndOne - 1)).isLessThanOrEqualTo(5);
    }

    private static long statements(String path, int items) throws Exception {
        var token = e2e.token("customer");
        var before = e2e.statements();
        var response = e2e.raw("GET", path, token, alpha, null, null);
        var used = e2e.statements() - before;
        var body = e2e.read(response, 200);
        if (items >= 0) {
            assertThat(body.get("items").size()).isEqualTo(items);
        }
        return used;
    }

    private static Map<String, JsonNode> walk(String currency, int limit) throws Exception {
        var found = new LinkedHashMap<String, JsonNode>();
        var first = path(customer, currency, "&limit=" + limit);
        var next = first;
        while (next != null) {
            var page = e2e.call("GET", next, "customer", "alpha", null, 200);
            assertThat(page.get("items").size()).isLessThanOrEqualTo(limit);
            for (var item : page.get("items")) {
                assertThat(found.put(item.get("variantId").asString(), item)).isNull();
            }
            next = page.get("nextAfterId").isNull() ? null : first + "&afterId=" + page.get("nextAfterId").asString();
        }
        return found;
    }

    private static String product(String status) {
        var id = UUID.randomUUID();
        e2e.jdbc.update("INSERT INTO catalog.products (tenant_id, id, name, slug, status) "
                + "VALUES (?::uuid, ?, 'Synthetic product', ?, ?)", alpha, id, "synthetic-" + id, status);
        return id.toString();
    }

    private static String variant(String product, String status, String currency, long price) {
        return variant(product, "Synthetic variant", status, currency, price);
    }

    private static String variant(String product, String name, String status, String currency, long price) {
        var id = UUID.randomUUID();
        e2e.jdbc.update("INSERT INTO catalog.product_variants (tenant_id, id, product_id, sku, display_name, status) "
                + "VALUES (?::uuid, ?, ?::uuid, ?, ?, ?)", alpha, id, product, "SYN-" + id, name, status);
        if (currency != null) {
            e2e.jdbc.update("INSERT INTO catalog.variant_base_prices (tenant_id, variant_id, currency_code, "
                    + "minor_units) VALUES (?::uuid, ?, ?, ?)", alpha, id, currency, price);
        }
        return id.toString();
    }

    private static void position(String variant, long onHand, long committed, long safety) {
        e2e.jdbc.update("INSERT INTO inventory.inventory_positions (tenant_id, variant_id, on_hand, committed, "
                + "backordered, safety_stock) VALUES (?::uuid, ?::uuid, ?, ?, 0, ?)", alpha, variant, onHand,
                committed, safety);
    }

    private static String path(String customerId, String currency, String rest) {
        return "/storefront/variants?customerId=" + customerId + "&currency=" + currency + rest;
    }

    private static HttpResponse<String> get(String path, String persona, String tenantKey, int status) throws Exception {
        var response = e2e.raw("GET", path, e2e.token(persona), e2e.tenant(tenantKey), null, null);
        assertThat(response.statusCode()).as("%s %s", persona, path).isEqualTo(status);
        return response;
    }
}
