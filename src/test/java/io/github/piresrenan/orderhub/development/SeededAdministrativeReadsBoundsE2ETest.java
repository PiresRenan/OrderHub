package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Why: every administrative read and creation must cost a fixed number of database statements whatever the page
 * holds, and none may carry secret material (ADR-0024, bounded work and privacy).
 * Covers: the statements of the 13 operations with one row and with many rows (the same count, at most the
 * recorded maximum), and the 13 response bodies, read as a whole, free of credentials, digests, fingerprints,
 * correlation identifiers, issuers and subjects.
 * Prevents: a per-row lookup (N+1) and a field that leaks what the protocol keeps private.
 */
class SeededAdministrativeReadsBoundsE2ETest {
    /** Largest statement count any operation may use, recorded in ADR-0024. */
    private static final long MAXIMUM_STATEMENTS = 14;
    private static final Pattern SECRET = Pattern.compile(
            "credential|digest|fingerprint|correlation|issuer|\"sub\"|subject(?!Id)|secret|password|token|sha-?\\d+|\"iss\"",
            Pattern.CASE_INSENSITIVE);

    private static SeededE2E e2e;
    private static String tenant;
    private static String organization;

    @BeforeAll static void start() throws Exception {
        e2e = SeededE2E.start();
        tenant = e2e.tenant("alpha");
        organization = e2e.organization("north");
        for (var index = 0; index < 105; index++) {
            e2e.call("PUT", "/platform/tenants/" + ClientIds.uuid(4), "platform", null, Map.of("name", "Bounds tenant " + index), 201);
        }
        for (var index = 0; index < 3; index++) {
            var id = ClientIds.uuid(7);
            e2e.call("PUT", "/platform/organizations/" + id, "platform", null, Map.of("name", "Bounds organization " + index), 201);
            e2e.call("PUT", "/platform/organizations/" + id + "/administrative-grants/" + e2e.user("org-viewer")
                    + "/permissions/ORGANIZATION_TENANTS_VIEW", "platform", null, null, 204);
        }
        var request = new java.util.HashMap<String, Object>(SeededE2E.operation());
        request.put("departmentId", e2e.placement("alpha").get("departmentId").asString());
        request.put("positionId", e2e.placement("alpha").get("positionId").asString());
        e2e.call("POST", "/administration/tenants/" + tenant + "/staff-provisioning", "staff", null, request, 200);
    }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    @Test
    void statementCountsDoNotGrowWithTheRowsOfAPage() throws Exception {
        var paged = new LinkedHashMap<String, String[]>();
        paged.put("platformListTenants", new String[] {"/platform/tenants", "platform"});
        paged.put("identityListTenantStaff", new String[] {"/administration/tenants/" + tenant + "/staff", "staff"});
        paged.put("identityListOpenStaffProvisioning", new String[] {"/administration/tenants/" + tenant + "/staff-provisioning", "staff"});
        paged.put("identityListWorkforceDepartments", new String[] {"/administration/tenants/" + tenant + "/workforce/departments", "staff"});
        paged.put("identityListWorkforcePositions", new String[] {"/administration/tenants/" + tenant + "/workforce/positions", "staff"});
        paged.put("identityListWorkforceRoles", new String[] {"/administration/tenants/" + tenant + "/workforce/roles", "staff"});
        paged.put("platformListOrganizationGrants", new String[] {"/platform/organizations/" + organization + "/administrative-grants", "platform"});
        paged.put("organizationDiscoverAdministered", new String[] {"/organizations", "org-viewer"});
        var report = new StringBuilder("STATEMENTS");
        for (var entry : paged.entrySet()) {
            var path = entry.getValue()[0];
            var persona = entry.getValue()[1];
            var one = measure("GET", path + "?limit=1", persona, null, 200);
            var many = measure("GET", path + "?limit=100", persona, null, 200);
            assertThat(many).as("%s: one row costs as many statements as a full page", entry.getKey()).isEqualTo(one);
            assertThat(many).as(entry.getKey()).isLessThanOrEqualTo(MAXIMUM_STATEMENTS);
            report.append(' ').append(entry.getKey()).append('=').append(many);
        }
        var single = new LinkedHashMap<String, Object[]>();
        single.put("platformGetTenant", new Object[] {"GET", "/platform/tenants/" + tenant, "platform", null, 200});
        single.put("platformEstablishTenant", new Object[] {"PUT", "/platform/tenants/" + tenant, "platform", Map.of("name", nameOf("/platform/tenants/" + tenant)), 200});
        single.put("platformGetOrganization", new Object[] {"GET", "/platform/organizations/" + organization, "platform", null, 200});
        single.put("platformEstablishOrganization", new Object[] {"PUT", "/platform/organizations/" + organization, "platform", Map.of("name", nameOf("/platform/organizations/" + organization)), 200});
        single.put("identityAdministrativeCapabilities", new Object[] {"GET", "/identity/administrative-capabilities", "org-viewer", null, 200});
        for (var entry : single.entrySet()) {
            var call = entry.getValue();
            var first = measure((String) call[0], (String) call[1], (String) call[2], call[3], (int) call[4]);
            var second = measure((String) call[0], (String) call[1], (String) call[2], call[3], (int) call[4]);
            assertThat(second).as(entry.getKey()).isEqualTo(first).isLessThanOrEqualTo(MAXIMUM_STATEMENTS);
            report.append(' ').append(entry.getKey()).append('=').append(second);
        }
        System.out.println(report);
    }

    @Test
    void noResponseBodyCarriesSecretMaterial() throws Exception {
        var bodies = List.of(
                get("/platform/tenants?limit=100", "platform"),
                get("/platform/tenants/" + tenant, "platform"),
                put("/platform/tenants/" + tenant, "platform", nameOf("/platform/tenants/" + tenant)),
                get("/platform/organizations/" + organization, "platform"),
                put("/platform/organizations/" + organization, "platform", nameOf("/platform/organizations/" + organization)),
                get("/platform/organizations/" + organization + "/administrative-grants?limit=100", "platform"),
                get("/organizations?limit=100", "org-viewer"),
                get("/identity/administrative-capabilities", "org-viewer"),
                get("/administration/tenants/" + tenant + "/staff?limit=100", "staff"),
                get("/administration/tenants/" + tenant + "/staff-provisioning?limit=100", "staff"),
                get("/administration/tenants/" + tenant + "/workforce/departments", "staff"),
                get("/administration/tenants/" + tenant + "/workforce/positions", "staff"),
                get("/administration/tenants/" + tenant + "/workforce/roles", "staff"));
        assertThat(bodies).hasSize(13);
        for (var body : bodies) {
            assertThat(body).isNotBlank();
            assertThat(SECRET.matcher(body).find()).as(body).isFalse();
        }
    }

    private static String nameOf(String path) throws Exception {
        return e2e.call("GET", path, "platform", null, null, 200).get("name").asString();
    }

    private static long measure(String method, String path, String persona, Object body, int status) throws Exception {
        var token = e2e.token(persona);
        var before = e2e.statements();
        var response = e2e.raw(method, path, token, null, body, null);
        var after = e2e.statements();
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(status);
        return after - before;
    }

    private static String get(String path, String persona) throws Exception {
        var response = e2e.raw("GET", path, e2e.token(persona), null, null, null);
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        return response.body();
    }

    private static String put(String path, String persona, String name) throws Exception {
        var response = e2e.raw("PUT", path, e2e.token(persona), null, Map.of("name", name), null);
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        return response.body();
    }
}
