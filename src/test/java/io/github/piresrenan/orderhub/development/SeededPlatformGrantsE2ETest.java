package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.piresrenan.orderhub.support.LockWaitHarness;
import tools.jackson.databind.JsonNode;

/**
 * Why: Platform authority must be passed on without anyone widening their own, and without the Platform ever
 * being left without a holder (ADR-0031).
 * Covers: listing, granting and revoking as desired state with evidence once per attempt, authority before any
 * target, the closed list of codes, self-grant, granting what the actor lacks, the last holder, Users whose issuer
 * is no longer trusted, and the races between revocations, between a revocation of the actor and its grant, and
 * between two equal grants.
 * Prevents: self-escalation, a permission nobody can restore and a lost or duplicated evidence row.
 */
class SeededPlatformGrantsE2ETest {
    private static final String BASE = "/platform/administrative-grants";
    private static final List<String> ALL = List.of("PLATFORM_GRANTS_MANAGE", "PLATFORM_ORGANIZATIONS_MANAGE",
            "PLATFORM_ORGANIZATIONS_VIEW", "PLATFORM_ORGANIZATION_GRANTS_MANAGE", "PLATFORM_TENANTS_MANAGE");
    private static SeededE2E e2e;

    @BeforeAll static void start() throws Exception { e2e = SeededE2E.start(); }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    /** Every test starts with the seeded operator as the only holder of all five permissions. */
    @BeforeEach
    void onlyTheOperatorHoldsAuthority() {
        e2e.jdbc.update("DELETE FROM access_control.administrative_grants WHERE scope_type = 'PLATFORM'");
        ALL.forEach(code -> hold("platform", code));
    }

    @Test
    void holdersAreListedByUserAndPaged() throws Exception {
        hold("outsider", "PLATFORM_TENANTS_MANAGE");
        var response = e2e.raw("GET", "/platform/administrative-grants", e2e.token("platform"), null, null, null);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        var body = e2e.read(response, 200);
        assertThat(body.get("items").size()).isEqualTo(2);
        assertThat(body.get("nextAfterUserId").isNull()).isTrue();
        for (var item : body.get("items")) {
            assertThat(item.propertyNames()).containsExactlyInAnyOrder("userId", "permissionCodes");
            var codes = strings(item.get("permissionCodes"));
            assertThat(codes).isEqualTo(item.get("userId").asString().equals(e2e.user("platform")) ? ALL
                    : List.of("PLATFORM_TENANTS_MANAGE"));
        }
        var first = e2e.call("GET", BASE + "?limit=1", "platform", null, null, 200);
        var cursor = first.get("nextAfterUserId").asString();
        var second = e2e.call("GET", BASE + "?limit=1&afterUserId=" + cursor, "platform", null, null, 200);
        assertThat(second.get("items").get(0).get("userId").asString()).isNotEqualTo(cursor);
        assertThat(second.get("nextAfterUserId").isNull()).isTrue();
        e2e.call("GET", BASE + "?limit=101", "platform", null, null, 400);
        e2e.call("GET", BASE, "outsider", null, null, 403);
        e2e.call("GET", BASE, null, null, null, 401);
    }

    @Test
    void grantAndRevokeStateTheWantedStateAndAlwaysLeaveEvidence() throws Exception {
        var path = "/platform/administrative-grants/" + e2e.user("outsider") + "/permissions/PLATFORM_TENANTS_MANAGE";
        var before = evidence("outsider").size();
        e2e.call("PUT", path, "platform", null, null, 204);
        e2e.call("PUT", path, "platform", null, null, 204);
        assertThat(held("outsider")).containsExactly("PLATFORM_TENANTS_MANAGE");
        e2e.call("DELETE", path, "platform", null, null, 204);
        e2e.call("DELETE", path, "platform", null, null, 204);
        assertThat(held("outsider")).isEmpty();
        assertThat(evidence("outsider").subList(before, before + 4)).containsExactly(
                "GRANT_PERMISSION:PLATFORM_TENANTS_MANAGE:APPLIED", "GRANT_PERMISSION:PLATFORM_TENANTS_MANAGE:NO_CHANGE",
                "REVOKE_PERMISSION:PLATFORM_TENANTS_MANAGE:APPLIED", "REVOKE_PERMISSION:PLATFORM_TENANTS_MANAGE:NO_CHANGE");
        assertThat(evidence("outsider")).hasSize(before + 4);
    }

    @Test
    void nobodyWidensItsOwnAuthorityOrGrantsWhatItLacks() throws Exception {
        hold("outsider", "PLATFORM_GRANTS_MANAGE");
        var evidence = evidenceCount();
        // Direct self-escalation, also by a holder that could grant the code to somebody else.
        e2e.call("PUT", path("platform", "PLATFORM_TENANTS_MANAGE"), "platform", null, null, 403);
        e2e.call("PUT", path("outsider", "PLATFORM_TENANTS_MANAGE"), "outsider", null, null, 403);
        // Granting a permission the actor does not hold.
        e2e.call("PUT", path("staff", "PLATFORM_TENANTS_MANAGE"), "outsider", null, null, 403);
        // Only the five Platform codes exist here: Organization, Tenant and unknown codes are refused alike.
        for (var code : new String[] {"ORGANIZATION_TENANTS_VIEW", "TENANT_MEMBERS_MANAGE", "CATALOG_MANAGE", "ROOT"}) {
            for (var method : new String[] {"PUT", "DELETE"}) {
                assertThat(e2e.call(method, path("staff", code), "platform", null, null, 400).get("code").asString())
                        .isEqualTo("invalid-administration-request");
            }
        }
        assertThat(held("platform")).isEqualTo(ALL);
        assertThat(held("staff")).isEmpty();
        assertThat(evidenceCount()).isEqualTo(evidence);
    }

    @Test
    void authorityIsReadBeforeAnyTarget() throws Exception {
        var absent = BASE + "/" + UUID.randomUUID() + "/permissions/PLATFORM_TENANTS_MANAGE";
        for (var method : new String[] {"PUT", "DELETE"}) {
            var existing = e2e.raw(method, path("staff", "PLATFORM_TENANTS_MANAGE"), e2e.token("outsider"), null, null, null);
            var missing = e2e.raw(method, absent, e2e.token("outsider"), null, null, null);
            assertThat(existing.statusCode()).isEqualTo(403);
            assertThat(missing.statusCode()).isEqualTo(403);
            assertThat(missing.body()).isEqualTo(existing.body());
            assertThat(e2e.call(method, absent, "platform", null, null, 404).get("code").asString())
                    .isEqualTo("administrative-target-not-found");
        }
        var withoutIdentity = UUID.randomUUID();
        e2e.jdbc.update("INSERT INTO users.users (id) VALUES (?)", withoutIdentity);
        e2e.call("PUT", BASE + "/" + withoutIdentity + "/permissions/PLATFORM_TENANTS_MANAGE", "platform", null, null, 404);
        e2e.call("DELETE", BASE + "/" + withoutIdentity + "/permissions/PLATFORM_TENANTS_MANAGE", "platform", null, null, 204);
    }

    @Test
    void noPermissionIsLeftWithoutAHolder() throws Exception {
        for (var code : ALL) {
            assertThat(e2e.call("DELETE", path("platform", code), "platform", null, null, 409).get("code").asString())
                    .isEqualTo("administrative-state-conflict");
        }
        assertThat(held("platform")).isEqualTo(ALL);
        // With a second holder the actor may leave.
        e2e.call("PUT", path("outsider", "PLATFORM_GRANTS_MANAGE"), "platform", null, null, 204);
        e2e.call("DELETE", path("platform", "PLATFORM_GRANTS_MANAGE"), "platform", null, null, 204);
        e2e.call("GET", BASE, "platform", null, null, 403);
    }

    @Test
    void aUserWhoCannotSignInAnyMoreReceivesNothing() throws Exception {
        var user = userOfARetiredIssuer();
        var path = BASE + "/" + user + "/permissions/PLATFORM_GRANTS_MANAGE";

        e2e.call("PUT", path, "platform", null, null, 404);
        assertThat(holders("PLATFORM_GRANTS_MANAGE")).isEqualTo(1);

        bind(user, e2e.issuer);
        e2e.call("PUT", path, "platform", null, null, 204);
    }

    @Test
    void aHolderWhoCannotSignInAnyMoreDoesNotCountAsTheLastOne() throws Exception {
        var user = userOfARetiredIssuer();
        hold(user, "PLATFORM_GRANTS_MANAGE");

        assertThat(e2e.call("DELETE", path("platform", "PLATFORM_GRANTS_MANAGE"), "platform", null, null, 409)
                .get("code").asString()).isEqualTo("administrative-state-conflict");
        assertThat(held("platform")).isEqualTo(ALL);

        e2e.call("DELETE", BASE + "/" + user + "/permissions/PLATFORM_GRANTS_MANAGE", "platform", null, null, 204);
        assertThat(holders("PLATFORM_GRANTS_MANAGE")).isEqualTo(1);
    }

    @Test
    void twoHoldersRevokingEachOtherLeaveExactlyOne() throws Exception {
        hold("outsider", "PLATFORM_GRANTS_MANAGE");
        var statuses = whileTheGrantsAreLocked(
                () -> status("DELETE", path("outsider", "PLATFORM_GRANTS_MANAGE"), "platform"),
                () -> status("DELETE", path("platform", "PLATFORM_GRANTS_MANAGE"), "outsider"));

        assertThat(statuses).containsExactlyInAnyOrder(204, 403);
        assertThat(holders("PLATFORM_GRANTS_MANAGE")).isEqualTo(1);
    }

    @Test
    void twoRevocationsOfTheSameCodeNeverRemoveBothHolders() throws Exception {
        hold("outsider", "PLATFORM_TENANTS_MANAGE");
        hold("staff", "PLATFORM_GRANTS_MANAGE");
        var statuses = whileTheGrantsAreLocked(
                () -> status("DELETE", path("platform", "PLATFORM_TENANTS_MANAGE"), "platform"),
                () -> status("DELETE", path("outsider", "PLATFORM_TENANTS_MANAGE"), "staff"));

        assertThat(statuses).containsExactlyInAnyOrder(204, 409);
        assertThat(holders("PLATFORM_TENANTS_MANAGE")).isEqualTo(1);
    }

    @Test
    void anActorRevokedWhileItGrantsGrantsNothing() throws Exception {
        var actor = UUID.fromString(e2e.user("platform"));
        var token = e2e.token("platform");
        var status = LockWaitHarness.runWhileHeld(e2e.jdbc.getDataSource(), connection -> execute(connection,
                "DELETE FROM access_control.administrative_grants WHERE user_id = '" + actor
                        + "' AND permission_code = 'PLATFORM_GRANTS_MANAGE'"),
                () -> e2e.raw("PUT", path("outsider", "PLATFORM_TENANTS_MANAGE"), token, null, null, null).statusCode());

        assertThat(status).isEqualTo(403);
        assertThat(held("outsider")).isEmpty();
    }

    @Test
    void twoEqualGrantsApplyOnce() throws Exception {
        var before = evidence("outsider").size();
        var path = path("outsider", "PLATFORM_ORGANIZATIONS_VIEW");
        var statuses = whileTheGrantsAreLocked(() -> status("PUT", path, "platform"), () -> status("PUT", path, "platform"));

        assertThat(statuses).containsExactly(204, 204);
        assertThat(evidence("outsider").subList(before, before + 2)).containsExactlyInAnyOrder(
                "GRANT_PERMISSION:PLATFORM_ORGANIZATIONS_VIEW:APPLIED", "GRANT_PERMISSION:PLATFORM_ORGANIZATIONS_VIEW:NO_CHANGE");
    }

    /** The steps of the operator guide for a second operator, over HTTP and without touching the database. */
    @Test
    void theFirstOperatorAddsASecondOneThroughAnInternalTenant() throws Exception {
        var tenant = "/administration/tenants/" + e2e.tenant("epsilon");
        var first = e2e.call("POST", tenant + "/initial-staff-provisioning", "platform", null, SeededE2E.operation(), 200);
        e2e.call("POST", "/identity/bootstrap/staff", "platform", null,
                Map.of("credential", first.get("credential").asString()), 200);
        var invitation = new HashMap<String, Object>(SeededE2E.operation());
        invitation.put("departmentId", SeededE2E.find(e2e.call("GET", tenant + "/workforce/departments", "platform", null, null,
                200).get("items"), "code", "OPERATIONS_V1").get("id").asString());
        invitation.put("positionId", SeededE2E.find(e2e.call("GET", tenant + "/workforce/positions", "platform", null, null,
                200).get("items"), "code", "OPERATIONS_V1").get("id").asString());
        invitation.put("initialRoleCode", "AUDITOR");
        var issued = e2e.call("POST", tenant + "/staff-provisioning", "platform", null, invitation, 200);
        e2e.call("POST", "/identity/bootstrap/staff", "unbound", null,
                Map.of("credential", issued.get("credential").asString()), 200);
        var second = e2e.call("GET", "/identity/administrative-capabilities", "unbound", null, null, 200)
                .get("userId").asString();

        for (var code : ALL) {
            e2e.call("PUT", BASE + "/" + second + "/permissions/" + code, "platform", null, null, 204);
        }
        e2e.call("GET", BASE, "unbound", null, null, 200);
    }

    /**
     * Holds a table lock that admits plain reads and refuses row locks and writes, until both requests wait on
     * it: both have then passed every unlocked read and must decide again under their row locks.
     */
    private static List<Integer> whileTheGrantsAreLocked(Callable<Integer> first, Callable<Integer> second) throws Exception {
        return LockWaitHarness.runWhileHeld(e2e.jdbc.getDataSource(),
                connection -> execute(connection, "LOCK TABLE access_control.administrative_grants IN EXCLUSIVE MODE"), 2, () -> {
                    try (var executor = Executors.newFixedThreadPool(2)) {
                        var answers = new ArrayList<Integer>();
                        for (Future<Integer> answer : executor.invokeAll(List.of(first, second))) {
                            answers.add(answer.get());
                        }
                        return answers;
                    }
                });
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static int status(String method, String path, String persona) throws Exception {
        return e2e.raw(method, path, e2e.token(persona), null, null, null).statusCode();
    }

    private static String path(String persona, String code) {
        return "/platform/administrative-grants/" + e2e.user(persona) + "/permissions/" + code;
    }

    private static void hold(String persona, String code) {
        hold(UUID.fromString(e2e.user(persona)), code);
    }

    private static void hold(UUID user, String code) {
        e2e.jdbc.update("INSERT INTO access_control.administrative_grants (grant_id, user_id, scope_type, permission_code) "
                + "VALUES (?, ?, 'PLATFORM', ?)", UUID.randomUUID(), user, code);
    }

    /** A User whose active binding is at an issuer that the server configuration no longer names. */
    private static UUID userOfARetiredIssuer() {
        var user = UUID.randomUUID();
        e2e.jdbc.update("INSERT INTO users.users (id) VALUES (?)", user);
        bind(user, "https://retired.example");
        return user;
    }

    private static void bind(UUID user, String issuer) {
        e2e.jdbc.update("INSERT INTO users.external_identity_bindings (issuer, subject, user_id) VALUES (?, ?, ?)",
                issuer, user.toString(), user);
    }

    private static List<String> held(String persona) {
        return e2e.jdbc.queryForList("SELECT permission_code FROM access_control.administrative_grants "
                + "WHERE user_id = ? AND scope_type = 'PLATFORM' ORDER BY permission_code COLLATE \"C\"", String.class,
                UUID.fromString(e2e.user(persona)));
    }

    private static int holders(String code) {
        return e2e.jdbc.queryForObject("SELECT count(*) FROM access_control.administrative_grants "
                + "WHERE scope_type = 'PLATFORM' AND permission_code = ?", Integer.class, code);
    }

    private static List<String> evidence(String persona) {
        return e2e.jdbc.queryForList("SELECT action_type || ':' || permission_code || ':' || outcome "
                + "FROM access_control.administrative_grant_audit_events WHERE target_user_id = ? AND scope_type = 'PLATFORM' "
                + "ORDER BY occurred_at, audit_event_id", String.class, UUID.fromString(e2e.user(persona)));
    }

    private static int evidenceCount() {
        return e2e.jdbc.queryForObject("SELECT count(*) FROM access_control.administrative_grant_audit_events", Integer.class);
    }

    private static List<String> strings(JsonNode array) {
        var values = new ArrayList<String>();
        array.forEach(value -> values.add(value.asString()));
        return values;
    }
}
