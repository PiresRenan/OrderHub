package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/**
 * Why: the console must read one Organization, create one without duplicating it, list who holds grants in it,
 * discover the Organizations a caller administers and read the caller's own capabilities (ADR-0024, operations 9
 * to 13).
 * Covers: creation outcomes and concurrency like the Tenant form, evidence once, denial before the lookup,
 * grants grouped by User and paged, discovery that skips Organizations that are not ACTIVE while the cursor still
 * advances (short and empty pages with a cursor), capabilities of a Platform holder, an Organization holder and a
 * User with nothing, and no-store on every success.
 * Prevents: a retry that creates a second Organization, a lookup before authorization, a discovery that treats a
 * short page as the end and a capabilities body that discloses more than the caller's own data.
 */
class SeededOrganizationAdministrationReadsE2ETest {
    private static SeededE2E e2e;

    @BeforeAll static void start() throws Exception { e2e = SeededE2E.start(); }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    @Test
    void capabilitiesDescribeOnlyTheCaller() throws Exception {
        var platform = response("/identity/administrative-capabilities", "platform");
        assertThat(platform.headers().firstValue("Cache-Control")).contains("no-store");
        var body = e2e.read(platform, 200);
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("userId", "platformPermissions", "hasOrganizationGrants");
        assertThat(body.get("userId").asString()).isEqualTo(e2e.user("platform"));
        assertThat(strings(body.get("platformPermissions"))).containsExactly("PLATFORM_GRANTS_MANAGE",
                "PLATFORM_ORGANIZATIONS_MANAGE",
                "PLATFORM_ORGANIZATIONS_VIEW", "PLATFORM_ORGANIZATION_GRANTS_MANAGE", "PLATFORM_TENANTS_MANAGE");
        assertThat(body.get("hasOrganizationGrants").asBoolean()).isFalse();

        var viewer = e2e.call("GET", "/identity/administrative-capabilities", "org-viewer", null, null, 200);
        assertThat(viewer.get("platformPermissions").size()).isZero();
        assertThat(viewer.get("hasOrganizationGrants").asBoolean()).isTrue();
        var outsider = e2e.call("GET", "/identity/administrative-capabilities", "outsider", null, null, 200);
        assertThat(outsider.get("userId").asString()).isEqualTo(e2e.user("outsider"));
        assertThat(outsider.get("platformPermissions").size()).isZero();
        assertThat(outsider.get("hasOrganizationGrants").asBoolean()).isFalse();
        e2e.call("GET", "/identity/administrative-capabilities", "unbound", null, null, 401);
    }

    @Test
    void readingOneOrganizationNeedsViewAuthorityBeforeTheLookup() throws Exception {
        var north = e2e.organization("north");
        var read = e2e.raw("GET", "/platform/organizations/" + north, e2e.token("platform"), null, null, null);
        assertThat(read.headers().firstValue("Cache-Control")).contains("no-store");
        var body = e2e.read(read, 200);
        assertThat(body.get("id").asString()).isEqualTo(north);
        assertThat(body.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(e2e.call("GET", "/platform/organizations/" + e2e.organization("dormant"), "platform", null, null, 200)
                .get("status").asString()).isEqualTo("SUSPENDED");
        assertThat(e2e.call("GET", "/platform/organizations/" + UUID.randomUUID(), "platform", null, null, 404).get("code").asString())
                .isEqualTo("administrative-target-not-found");
        for (var persona : new String[] {"staff", "outsider", "org-viewer"}) {
            var existing = e2e.raw("GET", "/platform/organizations/" + north, e2e.token(persona), null, null, null);
            var absent = e2e.raw("GET", "/platform/organizations/" + UUID.randomUUID(), e2e.token(persona), null, null, null);
            assertThat(existing.statusCode()).isEqualTo(403);
            assertThat(absent.statusCode()).isEqualTo(403);
            assertThat(absent.body()).isEqualTo(existing.body());
        }
    }

    @Test
    void establishingAnOrganizationIsRetrySafe() throws Exception {
        var id = ClientIds.uuid(7);
        var path = "/platform/organizations/" + id;
        var created = put(path, "platform", "Retry safe organization");
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.headers().firstValue("Location")).contains(path);
        assertThat(created.headers().firstValue("Cache-Control")).contains("no-store");
        var body = e2e.read(created, 201);
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("id", "name", "status");
        assertThat(e2e.call("GET", path, "platform", null, null, 200)).isEqualTo(body);

        var replay = put(path, "platform", " Retry safe organization ");
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(replay.headers().firstValue("Location")).isEmpty();
        assertThat(e2e.read(replay, 200)).isEqualTo(body);
        var other = put(path, "platform", "Another name");
        assertThat(other.statusCode()).isEqualTo(409);
        assertThat(e2e.read(other, 409).get("code").asString()).isEqualTo("administrative-state-conflict");
        assertThat(evidence(id)).containsExactly("CREATE_ORGANIZATION:APPLIED");
        assertThat(put("/platform/organizations/" + ClientIds.uuid(4), "platform", "Retry safe organization").statusCode()).isEqualTo(201);

        var before = e2e.jdbc.queryForObject("SELECT count(*) FROM organizations.organizations", Integer.class);
        for (var version : new int[] {1, 3, 5, 6, 8}) {
            assertThat(put("/platform/organizations/" + ClientIds.uuid(version), "platform", "Wrong version").statusCode()).isEqualTo(400);
        }
        for (var persona : new String[] {"staff", "outsider", "org-viewer"}) {
            assertThat(put("/platform/organizations/" + ClientIds.uuid(4), persona, "Denied").statusCode()).isEqualTo(403);
            assertThat(put(path, persona, "Denied").statusCode()).isEqualTo(403);
        }
        assertThat(e2e.jdbc.queryForObject("SELECT count(*) FROM organizations.organizations", Integer.class)).isEqualTo(before);

        var same = ClientIds.uuid(4);
        assertThat(race("/platform/organizations/" + same, "Concurrent equal", "Concurrent equal")).containsExactlyInAnyOrder(200, 201);
        var different = ClientIds.uuid(7);
        assertThat(race("/platform/organizations/" + different, "Concurrent first", "Concurrent second"))
                .containsExactlyInAnyOrder(201, 409);
        assertThat(evidence(same)).containsExactly("CREATE_ORGANIZATION:APPLIED");
        assertThat(evidence(different)).containsExactly("CREATE_ORGANIZATION:APPLIED");
    }

    @Test
    void grantsAreListedByUserAndPaged() throws Exception {
        var organization = ClientIds.uuid(4);
        put("/platform/organizations/" + organization, "platform", "Grant listing organization");
        var users = new ArrayList<String>();
        for (var persona : new String[] {"staff", "customer", "outsider", "beta-admin"}) {
            users.add(e2e.user(persona));
            e2e.call("PUT", "/platform/organizations/" + organization + "/administrative-grants/" + e2e.user(persona)
                    + "/permissions/ORGANIZATION_TENANTS_VIEW", "platform", null, null, 204);
        }
        var seen = new ArrayList<String>();
        String after = null;
        var pages = 0;
        do {
            var path = "/platform/organizations/" + organization + "/administrative-grants?limit=3"
                    + (after == null ? "" : "&afterUserId=" + after);
            var response = e2e.raw("GET", path, e2e.token("platform"), null, null, null);
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            var page = e2e.read(response, 200);
            for (var item : page.get("items")) {
                assertThat(item.propertyNames()).containsExactlyInAnyOrder("userId", "permissionCodes");
                assertThat(strings(item.get("permissionCodes"))).containsExactly("ORGANIZATION_TENANTS_VIEW");
                seen.add(item.get("userId").asString());
            }
            after = page.get("nextAfterUserId").isNull() ? null : page.get("nextAfterUserId").asString();
            pages++;
        } while (after != null);
        assertThat(pages).isEqualTo(2);
        assertThat(seen).containsExactlyElementsOf(users.stream().sorted(Comparator.naturalOrder()).toList());
        e2e.call("DELETE", "/platform/organizations/" + organization + "/administrative-grants/" + e2e.user("staff")
                + "/permissions/ORGANIZATION_TENANTS_VIEW", "platform", null, null, 204);
        assertThat(e2e.call("GET", "/platform/organizations/" + organization + "/administrative-grants", "platform", null, null, 200)
                .get("items").size()).isEqualTo(3);
        assertThat(e2e.call("GET", "/platform/organizations/" + e2e.organization("south") + "/administrative-grants", "platform", null, null, 200)
                .get("items").size()).isZero();
        e2e.call("GET", "/platform/organizations/" + UUID.randomUUID() + "/administrative-grants", "platform", null, null, 404);
        for (var persona : new String[] {"staff", "outsider", "org-viewer"}) {
            assertThat(e2e.raw("GET", "/platform/organizations/" + organization + "/administrative-grants", e2e.token(persona), null, null, null)
                    .statusCode()).isEqualTo(403);
            assertThat(e2e.raw("GET", "/platform/organizations/" + UUID.randomUUID() + "/administrative-grants", e2e.token(persona), null, null, null)
                    .statusCode()).isEqualTo(403);
        }
        for (var bad : List.of("limit=0", "limit=101", "limit=x", "afterUserId=nope")) {
            assertThat(e2e.raw("GET", "/platform/organizations/" + organization + "/administrative-grants?" + bad, e2e.token("platform"), null, null, null)
                    .statusCode()).as(bad).isEqualTo(400);
        }
    }

    @Test
    void discoverySkipsOrganizationsThatAreNotActiveWhileTheCursorAdvances() throws Exception {
        var ids = new ArrayList<UUID>();
        for (var index = 0; index < 3; index++) {
            ids.add(ClientIds.uuid(4));
        }
        ids.sort(Comparator.comparing(UUID::toString));
        for (var index = 0; index < ids.size(); index++) {
            put("/platform/organizations/" + ids.get(index), "platform", "Discovery organization " + index);
            e2e.call("PUT", "/platform/organizations/" + ids.get(index) + "/administrative-grants/" + e2e.user("alpha-terminated")
                    + "/permissions/ORGANIZATION_TENANTS_VIEW", "platform", null, null, 204);
        }
        e2e.call("PUT", "/platform/organizations/" + ids.get(0) + "/suspension", "platform", null, null, 204);
        e2e.call("PUT", "/platform/organizations/" + ids.get(1) + "/suspension", "platform", null, null, 204);

        var first = e2e.raw("GET", "/organizations?limit=1", e2e.token("alpha-terminated"), null, null, null);
        assertThat(first.headers().firstValue("Cache-Control")).contains("no-store");
        var page1 = e2e.read(first, 200);
        assertThat(page1.get("items").size()).as("short page: the Organization is suspended").isZero();
        assertThat(page1.get("nextAfterId").asString()).isEqualTo(ids.get(0).toString());
        var page2 = e2e.call("GET", "/organizations?limit=1&afterId=" + ids.get(0), "alpha-terminated", null, null, 200);
        assertThat(page2.get("items").size()).isZero();
        assertThat(page2.get("nextAfterId").asString()).isEqualTo(ids.get(1).toString());
        var page3 = e2e.call("GET", "/organizations?limit=1&afterId=" + ids.get(1), "alpha-terminated", null, null, 200);
        assertThat(page3.get("items").size()).isEqualTo(1);
        assertThat(page3.get("items").get(0).propertyNames()).containsExactlyInAnyOrder("id", "name");
        assertThat(page3.get("items").get(0).get("id").asString()).isEqualTo(ids.get(2).toString());
        assertThat(page3.get("nextAfterId").isNull()).isTrue();

        var everything = e2e.call("GET", "/organizations", "alpha-terminated", null, null, 200);
        assertThat(everything.get("items").size()).isEqualTo(1);
        assertThat(everything.get("nextAfterId").isNull()).isTrue();
        var viewer = e2e.call("GET", "/organizations", "org-viewer", null, null, 200);
        assertThat(viewer.get("items").size()).isEqualTo(1);
        assertThat(viewer.get("items").get(0).get("id").asString()).isEqualTo(e2e.organization("north"));
        var none = e2e.call("GET", "/organizations", "alpha-member-no-role", null, null, 200);
        assertThat(none.get("items").size()).isZero();
        assertThat(none.get("nextAfterId").isNull()).isTrue();
        for (var bad : List.of("limit=0", "limit=101", "limit=x", "afterId=nope")) {
            assertThat(e2e.raw("GET", "/organizations?" + bad, e2e.token("alpha-member-no-role"), null, null, null).statusCode()).as(bad).isEqualTo(400);
        }
    }

    private static List<Integer> race(String path, String firstName, String secondName) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        try {
            var token = e2e.token("platform");
            Callable<Integer> first = () -> send(path, token, firstName, ready, go);
            Callable<Integer> second = () -> send(path, token, secondName, ready, go);
            var futures = List.of(pool.submit(first), pool.submit(second));
            ready.await();
            go.countDown();
            var statuses = new ArrayList<Integer>();
            for (var future : futures) {
                statuses.add(future.get());
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private static int send(String path, String token, String name, CountDownLatch ready, CountDownLatch go) throws Exception {
        ready.countDown();
        go.await();
        return e2e.raw("PUT", path, token, null, Map.of("name", name), null).statusCode();
    }

    private static HttpResponse<String> put(String path, String persona, String name) throws Exception {
        return e2e.raw("PUT", path, e2e.token(persona), null, Map.of("name", name), null);
    }

    private static HttpResponse<String> response(String path, String persona) throws Exception {
        return e2e.raw("GET", path, e2e.token(persona), null, null, null);
    }

    private static List<String> strings(JsonNode array) {
        var values = new ArrayList<String>();
        array.forEach(value -> values.add(value.asString()));
        return values;
    }

    private static List<String> evidence(UUID organization) {
        return e2e.jdbc.queryForList("SELECT action_type || ':' || outcome FROM organizations.administrative_audit_events "
                + "WHERE organization_id = ? ORDER BY occurred_at, audit_event_id", String.class, organization);
    }
}
