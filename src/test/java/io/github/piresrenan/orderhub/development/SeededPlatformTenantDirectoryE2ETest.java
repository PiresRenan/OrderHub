package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.security.SecureRandom;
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
 * Why: the console must list and read Tenants and create one without ever duplicating it (ADR-0024, operations 1
 * to 3), and a retry after a lost response has to converge.
 * Covers: creation outcomes (new, repeat, other name, same name under another id), refused identifier versions,
 * denial before any lookup, concurrent equal and different requests, evidence written once, a Location that can
 * be read, no-store, keyset paging of every Tenant, and the placement of an attached Tenant.
 * Prevents: a second Tenant from a retry, an update through PUT, a lookup that precedes authorization and a list
 * that skips or repeats a Tenant.
 */
class SeededPlatformTenantDirectoryE2ETest {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static SeededE2E e2e;

    @BeforeAll static void start() throws Exception { e2e = SeededE2E.start(); }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    @Test
    void establishingIsRetrySafeAndNeverUpdates() throws Exception {
        var id = uuid(4);
        var path = "/platform/tenants/" + id;

        var created = put(path, "platform", "Retry safe tenant");
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.headers().firstValue("Location")).contains(path);
        assertThat(created.headers().firstValue("Cache-Control")).contains("no-store");
        var body = e2e.read(created, 201);
        assertThat(body.get("id").asString()).isEqualTo(id.toString());
        assertThat(body.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(body.get("organizationId").isNull()).isTrue();
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("id", "name", "status", "organizationId");
        // The Location is served: reading it returns the same Tenant.
        assertThat(e2e.call("GET", created.headers().firstValue("Location").orElseThrow(), "platform", null, null, 200)).isEqualTo(body);

        var replay = put(path, "platform", "  Retry safe tenant  ");
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(replay.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(replay.headers().firstValue("Location")).isEmpty();
        assertThat(e2e.read(replay, 200)).isEqualTo(body);

        var other = put(path, "platform", "Another name");
        assertThat(other.statusCode()).isEqualTo(409);
        assertThat(e2e.read(other, 409).get("code").asString()).isEqualTo("administrative-state-conflict");
        assertThat(put(path, "platform", "Another name").body()).isEqualTo(other.body());
        assertThat(e2e.call("GET", path, "platform", null, null, 200).get("name").asString()).isEqualTo("Retry safe tenant");
        assertThat(evidence(id)).containsExactly("CREATE_TENANT:APPLIED");

        var sameNameNewId = put("/platform/tenants/" + uuid(7), "platform", "Retry safe tenant");
        assertThat(sameNameNewId.statusCode()).isEqualTo(201);
        assertThat(e2e.read(sameNameNewId, 201).get("id").asString()).isNotEqualTo(id.toString());
        assertThat(e2e.jdbc.queryForObject("SELECT count(*) FROM tenants.tenants WHERE name = 'Retry safe tenant'", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void identifierVersionsAndMalformedRequestsAreRefusedBeforeAnythingIsWritten() throws Exception {
        var before = e2e.jdbc.queryForObject("SELECT count(*) FROM tenants.tenants", Integer.class);
        for (var version : new int[] {1, 2, 3, 5, 6, 8}) {
            assertThat(put("/platform/tenants/" + uuid(version), "platform", "Wrong version").statusCode()).as("v%d", version).isEqualTo(400);
        }
        for (var text : List.of("00000000-0000-0000-0000-000000000000", "ffffffff-ffff-ffff-ffff-ffffffffffff",
                "1-1-4-8-1", "not-a-uuid", uuid(4).toString().replace("-", ""))) {
            assertThat(put("/platform/tenants/" + text, "platform", "Malformed identifier").statusCode()).as(text).isEqualTo(400);
        }
        var good = "/platform/tenants/" + uuid(4);
        assertThat(e2e.raw("PUT", good, e2e.token("platform"), null, Map.of("name", "   "), null).statusCode()).isEqualTo(400);
        assertThat(e2e.raw("PUT", good, e2e.token("platform"), null, Map.of(), null).statusCode()).isEqualTo(400);
        assertThat(e2e.jdbc.queryForObject("SELECT count(*) FROM tenants.tenants", Integer.class)).isEqualTo(before);
        assertThat(put("/platform/tenants/" + uuid(7), "platform", "Version seven").statusCode()).isEqualTo(201);
    }

    @Test
    void deniedCallersAreRefusedBeforeTheTargetIsLookedUp() throws Exception {
        var existing = e2e.tenant("alpha");
        var absent = uuid(4).toString();
        var before = e2e.jdbc.queryForObject("SELECT count(*) FROM tenants.tenants", Integer.class);
        for (var persona : new String[] {"staff", "outsider", "org-viewer", "customer"}) {
            var answers = new ArrayList<String>();
            for (var target : List.of(existing, absent)) {
                var read = e2e.raw("GET", "/platform/tenants/" + target, e2e.token(persona), null, null, null);
                assertThat(read.statusCode()).as("%s GET %s", persona, target).isEqualTo(403);
                answers.add(read.body());
                assertThat(put("/platform/tenants/" + target, persona, "Denied").statusCode()).isEqualTo(403);
            }
            assertThat(answers.get(0)).as("existing and absent targets are refused identically").isEqualTo(answers.get(1));
            assertThat(e2e.raw("GET", "/platform/tenants", e2e.token(persona), null, null, null).statusCode()).isEqualTo(403);
        }
        assertThat(e2e.raw("PUT", "/platform/tenants/" + absent, null, null, Map.of("name", "Anonymous"), null).statusCode()).isEqualTo(401);
        assertThat(e2e.raw("GET", "/platform/tenants", null, null, null, null).statusCode()).isEqualTo(401);
        assertThat(e2e.jdbc.queryForObject("SELECT count(*) FROM tenants.tenants", Integer.class)).isEqualTo(before);
        assertThat(e2e.call("GET", "/platform/tenants/" + uuid(4), "platform", null, null, 404).get("code").asString())
                .isEqualTo("administrative-target-not-found");
    }

    @Test
    void concurrentRequestsConvergeOnOneTenant() throws Exception {
        var same = uuid(4);
        var equal = race(same, "Concurrent equal", "Concurrent equal");
        assertThat(equal).containsExactlyInAnyOrder(200, 201);
        var different = uuid(7);
        var conflicting = race(different, "Concurrent first", "Concurrent second");
        assertThat(conflicting).containsExactlyInAnyOrder(201, 409);
        assertThat(evidence(same)).containsExactly("CREATE_TENANT:APPLIED");
        assertThat(evidence(different)).containsExactly("CREATE_TENANT:APPLIED");
        assertThat(e2e.jdbc.queryForObject("SELECT count(*) FROM tenants.tenants WHERE id IN (?, ?)", Integer.class, same, different))
                .isEqualTo(2);
    }

    @Test
    void readReconcilesAnUnknownOutcomeAndCarriesThePlacement() throws Exception {
        var id = uuid(7);
        e2e.call("GET", "/platform/tenants/" + id, "platform", null, null, 404);
        put("/platform/tenants/" + id, "platform", "Placed tenant");
        var north = e2e.organization("north");
        e2e.call("PUT", "/platform/organizations/" + north + "/tenants/" + id, "platform", null, null, 204);

        var read = e2e.raw("GET", "/platform/tenants/" + id, e2e.token("platform"), null, null, null);
        assertThat(read.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(e2e.read(read, 200).get("organizationId").asString()).isEqualTo(north);
    }

    @Test
    void listingPagesThroughEveryTenantByIdentifier() throws Exception {
        for (var index = 0; index < 5; index++) {
            put("/platform/tenants/" + uuid(index % 2 == 0 ? 4 : 7), "platform", "Listed tenant " + index);
        }
        var expected = e2e.jdbc.queryForList("SELECT id::text FROM tenants.tenants ORDER BY id", String.class);
        var seen = new ArrayList<String>();
        String after = null;
        var pages = 0;
        do {
            var query = "/platform/tenants?limit=2" + (after == null ? "" : "&afterId=" + after);
            var response = e2e.raw("GET", query, e2e.token("platform"), null, null, null);
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            var page = e2e.read(response, 200);
            assertThat(page.get("items").size()).isLessThanOrEqualTo(2);
            page.get("items").forEach(item -> seen.add(item.get("id").asString()));
            after = page.get("nextAfterId").isNull() ? null : page.get("nextAfterId").asString();
            pages++;
        } while (after != null);

        assertThat(seen).containsExactlyElementsOf(expected);
        assertThat(pages).isEqualTo((expected.size() + 1) / 2);
        assertThat(seen).isSortedAccordingTo(Comparator.naturalOrder());
        var everything = e2e.call("GET", "/platform/tenants?limit=100", "platform", null, null, 200);
        assertThat(everything.get("items").size()).isEqualTo(expected.size());
        assertThat(everything.get("nextAfterId").isNull()).isTrue();
        assertThat(e2e.call("GET", "/platform/tenants", "platform", null, null, 200).get("items").size()).isEqualTo(expected.size());
        for (var bad : List.of("limit=0", "limit=101", "limit=-1", "limit=abc", "afterId=nope")) {
            assertThat(e2e.raw("GET", "/platform/tenants?" + bad, e2e.token("platform"), null, null, null).statusCode()).as(bad).isEqualTo(400);
        }
        var last = e2e.call("GET", "/platform/tenants?afterId=" + expected.getLast(), "platform", null, null, 200);
        assertThat(last.get("items").size()).isZero();
        assertThat(last.get("nextAfterId").isNull()).isTrue();
    }

    private static List<Integer> race(UUID id, String firstName, String secondName) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        try {
            var token = e2e.token("platform");
            Callable<Integer> first = () -> send(id, token, firstName, ready, go);
            Callable<Integer> second = () -> send(id, token, secondName, ready, go);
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

    private static int send(UUID id, String token, String name, CountDownLatch ready, CountDownLatch go) throws Exception {
        ready.countDown();
        go.await();
        return e2e.raw("PUT", "/platform/tenants/" + id, token, null, Map.of("name", name), null).statusCode();
    }

    private static HttpResponse<String> put(String path, String persona, String name) throws Exception {
        return e2e.raw("PUT", path, e2e.token(persona), null, Map.of("name", name), null);
    }

    private static List<String> evidence(UUID tenant) {
        return e2e.jdbc.queryForList("SELECT action_type || ':' || outcome FROM tenants.administrative_audit_events WHERE tenant_id = ?"
                + " ORDER BY occurred_at, audit_event_id", String.class, tenant);
    }

    /** A random UUID with the given version and the RFC 9562 variant. */
    private static UUID uuid(int version) {
        var bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        bytes[6] = (byte) ((bytes[6] & 0x0f) | (version << 4));
        bytes[8] = (byte) ((bytes[8] & 0x3f) | 0x80);
        var high = 0L;
        var low = 0L;
        for (var index = 0; index < 8; index++) {
            high = (high << 8) | (bytes[index] & 0xff);
            low = (low << 8) | (bytes[index + 8] & 0xff);
        }
        return new UUID(high, low);
    }
}
