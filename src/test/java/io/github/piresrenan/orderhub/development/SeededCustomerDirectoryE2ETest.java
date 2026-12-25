package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.github.piresrenan.orderhub.support.LockWaitHarness;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.JsonNode;

/**
 * Why: a company creates its own Customers, under a code it chooses, and finds them by that code.
 * Covers: creation, its repetition and its conflicts, the two reads, every refusal, two requests at once, the number
 * of statements of a page and that the reference never reaches logs, metric labels or error bodies.
 * Prevents: a duplicated Customer, two Customers under one code, a refusal that reveals what exists and a reference
 * copied into diagnostics.
 */
@ExtendWith(OutputCaptureExtension.class)
class SeededCustomerDirectoryE2ETest {
    private static SeededE2E e2e;
    private static String alpha;
    private static String beta;

    @BeforeAll static void start() throws Exception {
        e2e = SeededE2E.start();
        alpha = e2e.tenant("alpha");
        beta = e2e.tenant("beta");
    }

    @AfterAll static void stop() {
        if (e2e != null) {
            e2e.close();
        }
    }

    @Test
    void aCustomerIsCreatedOnceUnderItsReferenceAndReadWhereLocationSays() throws Exception {
        var id = UUID.randomUUID();
        var created = put("staff", alpha, id.toString(), "ONCE-1", 201);
        var location = created.headers().firstValue("Location").orElseThrow();
        assertThat(location).isEqualTo("/administration/tenants/" + alpha + "/customers/" + id);
        assertThat(created.headers().firstValue("Cache-Control")).contains("no-store");

        var read = e2e.call("GET", location, "staff", null, null, 200);
        assertThat(read.get("customerId").asString()).isEqualTo(id.toString());
        assertThat(read.get("reference").asString()).isEqualTo("ONCE-1");
        assertThat(read.get("accountLinked").asBoolean()).isFalse();
        assertThat(read.get("createdAt").asString()).isNotBlank();

        assertThat(e2e.read(put("staff", alpha, id.toString(), "ONCE-1", 200), 200)).isEqualTo(read);
        assertThat(put("staff", alpha, id.toString(), "ONCE-2", 409).body()).contains("administrative-state-conflict");
        var other = UUID.randomUUID();
        assertThat(put("staff", alpha, other.toString(), "ONCE-1", 409).body()).contains("customer-reference-in-use");
        e2e.call("GET", path(alpha) + "/" + other, "staff", null, null, 404);
        put("beta-admin", beta, other.toString(), "ONCE-1", 201);

        assertThat(events(id)).isEqualTo(1);
        assertThat(events(other)).isEqualTo(1);
        assertThat(e2e.call("GET", location, "staff", null, null, 200)).isEqualTo(read);
    }

    @Test
    void aPageFollowsTheCustomerIdentifierAndTheReferenceFindsOne() throws Exception {
        var id = UUID.randomUUID();
        put("staff", alpha, id.toString(), "FIND-ME", 201);

        var found = e2e.call("GET", "/administration/tenants/" + alpha + "/customers?reference=FIND-ME", "staff", null,
                null, 200);
        assertThat(found.get("items").size()).isEqualTo(1);
        assertThat(found.get("items").get(0).get("customerId").asString()).isEqualTo(id.toString());
        assertThat(found.get("nextAfterId").isNull()).isTrue();
        assertThat(e2e.call("GET", path(alpha) + "?reference=find-me", "staff", null, null, 200).get("items").size())
                .isZero();
        assertThat(e2e.call("GET", path(beta) + "?reference=FIND-ME", "beta-admin", null, null, 200).get("items").size())
                .isZero();

        var all = walk(path(alpha) + "?limit=1");
        assertThat(all).isSorted().contains(id.toString()).doesNotHaveDuplicates();
        var linked = 0;
        for (var item : e2e.call("GET", path(alpha) + "?limit=100", "staff", null, null, 200).get("items")) {
            linked += item.get("accountLinked").asBoolean() ? 1 : 0;
        }
        assertThat(linked).isPositive();
    }

    @Test
    void invalidIdentifiersReferencesAndPagesAreRejected() throws Exception {
        put("staff", alpha, "00000000-0000-0000-0000-000000000000", "BAD-ID", 400);
        put("staff", alpha, "not-a-uuid", "BAD-ID", 400);
        for (var reference : new String[] {"", "-leading", "two words", "a".repeat(65), null}) {
            put("staff", alpha, UUID.randomUUID().toString(), reference, 400);
        }
        for (var query : List.of("?limit=0", "?limit=101", "?reference=ONCE&afterId=" + UUID.randomUUID())) {
            e2e.call("GET", path(alpha) + query, "staff", null, null, 400);
        }
    }

    @Test
    void anAbsentCustomerAndOneOfAnotherTenantAreTheSameAnswer() throws Exception {
        var foreign = UUID.randomUUID();
        put("beta-admin", beta, foreign.toString(), "FOREIGN-1", 201);

        var absent = get("staff", path(alpha) + "/" + UUID.randomUUID(), 404).body();

        assertThat(absent).contains("customer-not-found");
        assertThat(get("staff", path(alpha) + "/" + foreign, 404).body()).isEqualTo(absent);
    }

    @Test
    void everyRefusalIsTheSameAndViewingDoesNotAllowCreating() throws Exception {
        var existing = UUID.randomUUID();
        put("staff", alpha, existing.toString(), "REFUSAL-1", 201);
        var refused = put("alpha-member-no-role", alpha, existing.toString(), "REFUSAL-1", 403).body();
        assertThat(refused).contains("identity-lifecycle-unavailable");
        for (var persona : new String[] {"alpha-member-no-role", "customer", "beta-admin"}) {
            var fresh = UUID.randomUUID();
            assertThat(put(persona, alpha, fresh.toString(), "REFUSAL-2", 403).body()).isEqualTo(refused);
            assertThat(put(persona, alpha, existing.toString(), "OTHER", 403).body()).isEqualTo(refused);
            assertThat(get(persona, path(alpha), 403).body()).isEqualTo(refused);
            assertThat(get(persona, path(alpha) + "/" + existing, 403).body()).isEqualTo(refused);
            assertThat(get(persona, path(alpha) + "/" + fresh, 403).body()).isEqualTo(refused);
            assertThat(events(fresh)).isZero();
        }
        assertThat(put("staff", UUID.randomUUID().toString(), UUID.randomUUID().toString(), "REFUSAL-3", 403).body())
                .isEqualTo(refused);

        enterAs("AUDITOR");
        get("unbound", path(alpha), 200);
        get("unbound", path(alpha) + "/" + existing, 200);
        assertThat(put("unbound", alpha, UUID.randomUUID().toString(), "REFUSAL-4", 403).body()).isEqualTo(refused);
    }

    @Test
    void aSuspendedTenantNeitherCreatesNorReads() throws Exception {
        var gamma = e2e.tenant("gamma");
        put("multi-tenant-staff", gamma, UUID.randomUUID().toString(), "GAMMA-1", 201);
        e2e.call("PUT", "/platform/tenants/" + gamma + "/suspension", "platform", null, null, 204);
        try {
            put("multi-tenant-staff", gamma, UUID.randomUUID().toString(), "GAMMA-2", 403);
            get("multi-tenant-staff", path(gamma), 403);
        } finally {
            e2e.call("DELETE", "/platform/tenants/" + gamma + "/suspension", "platform", null, null, 204);
        }
    }

    @Test
    void aCustomerIsNotCreatedWhenItsEvidenceCannotBeWritten() throws Exception {
        var id = UUID.randomUUID();
        e2e.jdbc.execute("ALTER TABLE customers.customer_profile_events ADD CONSTRAINT ck_test_refused_evidence "
                + "CHECK (customer_id <> '" + id + "') NOT VALID");
        try {
            put("staff", alpha, id.toString(), "EVIDENCE-1", 500);
            get("staff", path(alpha) + "/" + id, 404);
        } finally {
            e2e.jdbc.execute("ALTER TABLE customers.customer_profile_events DROP CONSTRAINT ck_test_refused_evidence");
        }
        put("staff", alpha, id.toString(), "EVIDENCE-1", 201);
        assertThat(events(id)).isEqualTo(1);
    }

    @Test
    void twoEqualCreationsAtOnceLeaveOneCustomerAndOneEvidence() throws Exception {
        var id = UUID.randomUUID().toString();

        var statuses = atOnce(id, "RACE-SAME", id, "RACE-SAME");

        assertThat(statuses).containsExactlyInAnyOrder(201, 200);
        assertThat(events(UUID.fromString(id))).isEqualTo(1);
    }

    @Test
    void twoCustomersAskingForOneReferenceAtOnceLeaveOnlyOne() throws Exception {
        var first = UUID.randomUUID().toString();
        var second = UUID.randomUUID().toString();

        var statuses = atOnce(first, "RACE-REF", second, "RACE-REF");

        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(events(UUID.fromString(first)) + events(UUID.fromString(second))).isEqualTo(1);
    }

    @Test
    void aPageCostsTheSameStatementsForOneRowAndForAHundred() throws Exception {
        for (var index = 0; index < 100; index++) {
            put("beta-admin", beta, UUID.randomUUID().toString(), "PAGE-" + index, 201);
        }
        var bearer = e2e.token("beta-admin");

        var one = statements(bearer, path(beta) + "?limit=1", 1);
        var hundred = statements(bearer, path(beta) + "?limit=100", 100);

        assertThat(hundred).isEqualTo(one);
    }

    @Test
    void theReferenceNeverReachesLogsMetricLabelsOrErrorBodies(CapturedOutput output) throws Exception {
        var sentinel = "SENTINEL-7c1e9b42";
        var id = UUID.randomUUID().toString();
        put("staff", alpha, id, sentinel, 201);
        put("staff", alpha, id, sentinel, 200);
        var errors = new ArrayList<String>();
        errors.add(put("staff", alpha, UUID.randomUUID().toString(), sentinel, 409).body());
        errors.add(put("staff", alpha, id, "X" + sentinel, 409).body());
        errors.add(put("staff", alpha, id, "-" + sentinel, 400).body());
        errors.add(put("alpha-member-no-role", alpha, id, sentinel, 403).body());
        errors.add(get("staff", path(alpha) + "?reference=" + sentinel + "&afterId=" + id, 400).body());
        get("staff", path(alpha) + "?reference=" + sentinel, 200);

        assertThat(errors).noneMatch(body -> body.contains(sentinel));
        assertThat(output.getAll()).doesNotContain(sentinel);
        assertThat(e2e.bean(MeterRegistry.class).getMeters())
                .flatMap(meter -> meter.getId().getTags())
                .noneMatch(tag -> tag.getValue().contains(sentinel));
    }

    /** Both requests are held at the insert, then released together. */
    private static List<Integer> atOnce(String firstId, String firstReference, String secondId, String secondReference)
            throws Exception {
        var bearer = e2e.token("staff");
        return LockWaitHarness.runWhileHeld(e2e.jdbc.getDataSource(), connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("LOCK TABLE customers.customer_profiles IN SHARE MODE");
            }
        }, 2, () -> {
            var first = CompletableFuture.supplyAsync(() -> status(bearer, firstId, firstReference));
            var second = CompletableFuture.supplyAsync(() -> status(bearer, secondId, secondReference));
            return List.of(first.get(), second.get());
        });
    }

    private static int status(String bearer, String id, String reference) {
        try {
            return e2e.raw("PUT", path(alpha) + "/" + id, bearer, null, Map.of("reference", reference), null)
                    .statusCode();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static long statements(String bearer, String path, int rows) throws Exception {
        var before = e2e.statements();
        var page = e2e.read(e2e.raw("GET", path, bearer, null, null, null), 200);
        var used = e2e.statements() - before;
        assertThat(page.get("items").size()).isEqualTo(rows);
        System.out.println("statements identityListCustomers rows=" + rows + " count=" + used);
        return used;
    }

    private static List<String> walk(String first) throws Exception {
        var ids = new ArrayList<String>();
        var next = first;
        while (next != null) {
            var page = e2e.call("GET", next, "staff", null, null, 200);
            for (JsonNode item : page.get("items")) {
                ids.add(item.get("customerId").asString());
            }
            next = page.get("nextAfterId").isNull() ? null : first + "&afterId=" + page.get("nextAfterId").asString();
        }
        return ids;
    }

    private static void enterAs(String role) throws Exception {
        var base = "/administration/tenants/" + alpha;
        var request = new HashMap<String, Object>(SeededE2E.operation());
        request.put("departmentId", operations(base + "/workforce/departments"));
        request.put("positionId", operations(base + "/workforce/positions"));
        request.put("initialRoleCode", role);
        var issued = e2e.call("POST", base + "/staff-provisioning", "staff", null, request, 200);
        e2e.call("POST", "/identity/bootstrap/staff", "unbound", null,
                Map.of("credential", issued.get("credential").asString()), 200);
    }

    private static String operations(String catalog) throws Exception {
        return SeededE2E.find(e2e.call("GET", catalog, "staff", null, null, 200).get("items"), "code", "OPERATIONS_V1")
                .get("id").asString();
    }

    private static int events(UUID customerId) {
        return e2e.jdbc.queryForObject("SELECT count(*) FROM customers.customer_profile_events WHERE customer_id = ?",
                Integer.class, customerId);
    }

    private static String path(String tenant) {
        return "/administration/tenants/" + tenant + "/customers";
    }

    private static HttpResponse<String> put(String persona, String tenant, String id, String reference, int status)
            throws Exception {
        var body = new HashMap<String, Object>();
        body.put("reference", reference);
        var response = e2e.raw("PUT", path(tenant) + "/" + id, e2e.token(persona), null, body, null);
        e2e.read(response, status);
        return response;
    }

    private static HttpResponse<String> get(String persona, String path, int status) throws Exception {
        var response = e2e.raw("GET", path, e2e.token(persona), null, null, null);
        e2e.read(response, status);
        return response;
    }
}
