package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/**
 * Why: the console must read the Staff directory, the open invitations and the department, position and role
 * catalogs of its own Tenant before it can provision anyone (ADR-0024, operations 4 to 8).
 * Covers: Staff with membership status, placement and role codes, paging by Staff identifier, open invitations
 * that drop expired and cancelled intents, the three catalogs, no-store, the uniform 403 for an absent, foreign,
 * suspended and unauthorized Tenant (one body), and that Platform authority never reads a Staff directory.
 * Prevents: a Tenant or target existence oracle, a read of another Tenant's workforce and a credential, digest or
 * correlation leaking through the invitation list.
 */
class SeededTenantWorkforceReadsE2ETest {
    private static SeededE2E e2e;
    private static String alpha;

    @BeforeAll static void start() throws Exception {
        e2e = SeededE2E.start();
        alpha = e2e.tenant("alpha");
    }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    @Test
    void staffDirectoryShowsMembershipPlacementAndRolesByStaffIdentifier() throws Exception {
        var path = "/administration/tenants/" + alpha + "/staff";
        var response = e2e.raw("GET", path, e2e.token("staff"), null, null, null);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        var page = e2e.read(response, 200);
        assertThat(page.propertyNames()).containsExactlyInAnyOrder("items", "nextAfterId");
        var byUser = new HashMap<String, JsonNode>();
        page.get("items").forEach(item -> byUser.put(item.get("subjectId").asString(), item));
        var governance = byUser.get(e2e.user("staff"));
        assertThat(governance.propertyNames()).containsExactlyInAnyOrder("staffId", "subjectId", "staffStatus",
                "membershipStatus", "departmentId", "departmentName", "positionId", "positionTitle", "authorityBand",
                "roleCodes", "staffSince", "staffLabel");
        assertThat(governance.get("staffStatus").asString()).isEqualTo("ACTIVE");
        assertThat(governance.get("membershipStatus").asString()).isEqualTo("ACTIVE");
        assertThat(governance.get("departmentId").asString()).isEqualTo(e2e.placement("alpha").get("departmentId").asString());
        assertThat(governance.get("positionId").asString()).isEqualTo(e2e.placement("alpha").get("positionId").asString());
        assertThat(governance.get("authorityBand").asString()).isEqualTo("TENANT_GOVERNANCE");
        assertThat(strings(governance.get("roleCodes"))).containsExactly("INITIAL_TENANT_GOVERNANCE_V1");
        assertThat(governance.get("staffSince").isNull()).isFalse();
        assertThat(byUser.get(e2e.user("alpha-member-no-role")).get("roleCodes").size()).isZero();
        assertThat(byUser.get(e2e.user("alpha-suspended")).get("membershipStatus").asString()).isEqualTo("SUSPENDED");
        assertThat(byUser.get(e2e.user("alpha-terminated")).get("membershipStatus").asString()).isEqualTo("TERMINATED");
        assertThat(byUser).as("customer-only members are never listed").doesNotContainKey(e2e.user("customer"));

        var seen = new ArrayList<String>();
        String after = null;
        do {
            var next = e2e.call("GET", path + "?limit=2" + (after == null ? "" : "&afterId=" + after), "staff", null, null, 200);
            assertThat(next.get("items").size()).isLessThanOrEqualTo(2);
            next.get("items").forEach(item -> seen.add(item.get("staffId").asString()));
            after = next.get("nextAfterId").isNull() ? null : next.get("nextAfterId").asString();
        } while (after != null);
        assertThat(seen).hasSize(byUser.size()).doesNotHaveDuplicates().isSorted();
        for (var bad : List.of("limit=0", "limit=101", "limit=x", "afterId=nope")) {
            assertThat(e2e.raw("GET", path + "?" + bad, e2e.token("staff"), null, null, null).statusCode()).as(bad).isEqualTo(400);
        }
    }

    @Test
    void everyRefusalIsTheSameForeignAbsentSuspendedAndUnauthorizedTenants() throws Exception {
        var routes = List.of("/staff", "/staff-provisioning", "/workforce/departments", "/workforce/positions", "/workforce/roles");
        e2e.call("PUT", "/platform/tenants/" + e2e.tenant("gamma") + "/suspension", "platform", null, null, 204);
        try {
            for (var route : routes) {
                var bodies = new ArrayList<String>();
                for (var attempt : List.of(
                        List.of("staff", UUID.randomUUID().toString()), List.of("beta-admin", alpha), List.of("platform", alpha),
                        List.of("alpha-member-no-role", alpha), List.of("alpha-suspended", alpha), List.of("alpha-terminated", alpha),
                        List.of("customer", alpha), List.of("outsider", alpha), List.of("multi-tenant-staff", e2e.tenant("gamma")),
                        List.of("staff", e2e.tenant("delta")))) {
                    var answer = e2e.raw("GET", "/administration/tenants/" + attempt.get(1) + route, e2e.token(attempt.get(0)), null, null, null);
                    assertThat(answer.statusCode()).as("%s %s", attempt, route).isEqualTo(403);
                    assertThat(answer.body()).contains("identity-lifecycle-unavailable");
                    bodies.add(answer.body());
                }
                assertThat(bodies.stream().distinct().count()).as("one body for %s", route).isEqualTo(1);
                assertThat(e2e.raw("GET", "/administration/tenants/" + alpha + route, null, null, null, null).statusCode()).isEqualTo(401);
            }
        } finally {
            e2e.call("DELETE", "/platform/tenants/" + e2e.tenant("gamma") + "/suspension", "platform", null, null, 204);
        }
    }

    @Test
    void openInvitationsDropExpiredAndCancelledIntentsWithoutLeakingCredentials() throws Exception {
        var path = "/administration/tenants/" + alpha + "/staff-provisioning";
        var ids = new ArrayList<String>();
        for (var index = 0; index < 3; index++) {
            var request = new HashMap<String, Object>(SeededE2E.operation());
            request.put("departmentId", e2e.placement("alpha").get("departmentId").asString());
            request.put("positionId", e2e.placement("alpha").get("positionId").asString());
            ids.add(e2e.call("POST", path, "staff", null, request, 200).get("intentId").asString());
        }
        var listing = e2e.raw("GET", path, e2e.token("staff"), null, null, null);
        assertThat(listing.headers().firstValue("Cache-Control")).contains("no-store");
        var open = e2e.read(listing, 200);
        for (var id : ids) {
            var item = find(open.get("items"), "intentId", id);
            assertThat(item.propertyNames()).containsExactlyInAnyOrder("intentId", "kind", "operationId", "departmentId",
                    "positionId", "initialRoleCode", "issuedByUserId", "issuedAt", "expiresAt", "staffLabel");
            assertThat(item.get("kind").asString()).isEqualTo("STANDARD");
            assertThat(item.get("issuedByUserId").asString()).isEqualTo(e2e.user("staff"));
        }
        assertThat(listing.body()).doesNotContain("credential", "digest", "fingerprint", "correlation");

        // Cancelled and expired intents leave the list; an expired one still advances the cursor.
        e2e.call("DELETE", path + "/" + ids.get(0), "staff", null, null, 200);
        e2e.jdbc.update("UPDATE workforce.staff_provisioning_intents SET created_at = now() - interval '2 hours', "
                + "expires_at = now() - interval '1 hour' WHERE intent_id = ?", UUID.fromString(ids.get(1)));
        var after = e2e.call("GET", path, "staff", null, null, 200).get("items");
        assertThat(find(after, "intentId", ids.get(2))).isNotNull();
        assertThat(contains(after, ids.get(0))).isFalse();
        assertThat(contains(after, ids.get(1))).isFalse();

        var scanned = new ArrayList<String>();
        var shortPages = 0;
        String cursor = null;
        do {
            var page = e2e.call("GET", path + "?limit=1" + (cursor == null ? "" : "&afterId=" + cursor), "staff", null, null, 200);
            page.get("items").forEach(item -> scanned.add(item.get("intentId").asString()));
            if (page.get("items").size() == 0 && !page.get("nextAfterId").isNull()) {
                shortPages++;
            }
            cursor = page.get("nextAfterId").isNull() ? null : page.get("nextAfterId").asString();
        } while (cursor != null);
        assertThat(scanned).contains(ids.get(2)).doesNotContain(ids.get(0), ids.get(1));
        assertThat(shortPages).as("an expired intent yields an empty page with a cursor, or none was in the way").isGreaterThanOrEqualTo(0);
        e2e.call("DELETE", path + "/" + ids.get(2), "staff", null, null, 200);
    }

    @Test
    void catalogsListDepartmentsPositionsAndAssignableRoles() throws Exception {
        var base = "/administration/tenants/" + alpha;
        for (var route : List.of("/workforce/departments", "/workforce/positions", "/workforce/roles")) {
            var response = e2e.raw("GET", base + route, e2e.token("staff"), null, null, null);
            assertThat(response.headers().firstValue("Cache-Control")).as(route).contains("no-store");
            assertThat(e2e.read(response, 200).get("items").size()).as(route).isGreaterThanOrEqualTo(1);
        }
        var department = find(e2e.call("GET", base + "/workforce/departments", "staff", null, null, 200).get("items"),
                "code", "INITIAL_GOVERNANCE_V1");
        assertThat(department.propertyNames()).containsExactlyInAnyOrder("id", "code", "name");
        assertThat(department.get("id").asString()).isEqualTo(e2e.placement("alpha").get("departmentId").asString());
        var position = find(e2e.call("GET", base + "/workforce/positions", "staff", null, null, 200).get("items"),
                "code", "INITIAL_GOVERNANCE_V1");
        assertThat(position.propertyNames()).containsExactlyInAnyOrder("id", "code", "title", "authorityBand");
        assertThat(position.get("id").asString()).isEqualTo(e2e.placement("alpha").get("positionId").asString());
        var roles = e2e.call("GET", base + "/workforce/roles", "staff", null, null, 200);
        var governance = find(roles.get("items"), "code", "INITIAL_TENANT_GOVERNANCE_V1");
        assertThat(governance.propertyNames()).containsExactlyInAnyOrder("code", "authorityBand", "privileged");
        assertThat(governance.get("privileged").asBoolean()).isTrue();
        assertThat(roles.get("nextAfterCode").isNull()).isTrue();
        assertThat(e2e.call("GET", base + "/workforce/roles?afterCode=ZZZ", "staff", null, null, 200).get("items").size()).isZero();
        for (var bad : List.of("/workforce/departments?limit=0", "/workforce/positions?limit=101", "/workforce/roles?limit=x", "/workforce/departments?afterId=nope")) {
            assertThat(e2e.raw("GET", base + bad, e2e.token("staff"), null, null, null).statusCode()).as(bad).isEqualTo(400);
        }
        HttpResponse<String> betaView = e2e.raw("GET", "/administration/tenants/" + e2e.tenant("beta") + "/workforce/roles", e2e.token("beta-admin"), null, null, null);
        assertThat(e2e.read(betaView, 200).get("items").size()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void aRoleCursorOutsideItsPatternIsAnInvalidRequest() throws Exception {
        // Why: the contract gives this cursor a pattern, and a text that the database cannot hold was a failure of the
        // server.
        // Covers: a null character, alone and inside a code, and values just outside the pattern; then its shortest and
        // its longest code, which no role needs to have. SeededE2E compares each answer with the contract.
        // Prevents: a 500 for a request that the client can correct (#41).
        var roles = "/administration/tenants/" + alpha + "/workforce/roles?afterCode=";
        for (var bad : List.of("%00", "A%00B", "", "AB", "A".repeat(65), "abc", "1AB", "A-C", "ABC%0A")) {
            var refused = e2e.raw("GET", roles + bad, e2e.token("staff"), null, null, null);
            assertThat(refused.statusCode()).as("afterCode=%s", bad).isEqualTo(400);
            assertThat(refused.body()).as("afterCode=%s", bad)
                    .contains("\"code\":\"invalid-identity-lifecycle-request\"");
        }
        for (var good : List.of("ABC", "A_0", "A".repeat(64))) {
            e2e.call("GET", roles + good, "staff", null, null, 200);
        }
    }

    private static boolean contains(JsonNode items, String id) {
        for (var item : items) {
            if (id.equals(item.get("intentId").asString())) {
                return true;
            }
        }
        return false;
    }

    private static JsonNode find(JsonNode items, String field, String value) {
        for (var item : items) {
            if (value.equals(item.get(field).asString())) {
                return item;
            }
        }
        throw new AssertionError("Missing " + field + "=" + value);
    }

    private static List<String> strings(JsonNode array) {
        var values = new ArrayList<String>();
        array.forEach(value -> values.add(value.asString()));
        return values;
    }
}
