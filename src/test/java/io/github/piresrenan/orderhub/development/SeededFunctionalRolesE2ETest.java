package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/**
 * Why: a Staff member enters with the role of its work under a ceiling of its own, never with that of the first
 * governor (ADR-0026).
 * Covers: an invitation with a functional role accepted end to end and bounded by it, the delegation of every
 * functional role, and the role matrix of the ADR against the database and the contract.
 * Prevents: a role that governs, a permission that reaches a role unnoticed and a role no position can hold.
 */
class SeededFunctionalRolesE2ETest {
    private static final Set<String> GOVERNING = Set.of("TENANT_MEMBERS_MANAGE", "TENANT_ROLES_ASSIGN",
            "TENANT_PRIVILEGED_ROLES_ASSIGN");
    private static SeededE2E e2e;

    @BeforeAll static void start() throws Exception { e2e = SeededE2E.start(); }

    @AfterAll static void stop() { if (e2e != null) e2e.close(); }

    @Test
    void aCatalogManagerEntersAndIsBoundedByItsRole() throws Exception {
        var base = "/administration/tenants/" + e2e.tenant("alpha");
        var issued = e2e.call("POST", base + "/staff-provisioning", "staff", null, invitation("CATALOG_MANAGER"), 200);
        e2e.call("POST", "/identity/bootstrap/staff", "unbound", null,
                Map.of("credential", issued.get("credential").asString()), 200);

        e2e.call("POST", "/catalog/products", "unbound", "alpha",
                Map.of("id", UUID.randomUUID(), "name", "Functional product", "slug", "functional-product"), 201);
        e2e.call("POST", "/inventory/receipts", "unbound", "alpha", Map.of("operationId", UUID.randomUUID(),
                "variantId", e2e.variant("alpha", "PAPER-LETTER"), "quantity", 1, "reason", "E2E_DENIED"), 403);
        e2e.call("GET", base + "/staff", "unbound", null, null, 403);
        // The open invitations carry the Staff label: reading the Catalog does not give them.
        e2e.call("GET", base + "/staff-provisioning", "unbound", null, null, 403);
    }

    @Test
    void theGovernorDelegatesEveryFunctionalRoleIntoTheOperationsPosition() throws Exception {
        for (var role : documentedRoles().keySet()) {
            var path = "/administration/tenants/" + e2e.tenant("alpha") + "/staff-provisioning";
            var issued = e2e.call("POST", path, "staff", null, invitation(role), 200);
            e2e.call("DELETE", path + "/" + issued.get("intentId").asString(), "staff", null, null, 200);
        }
    }

    @Test
    void theDocumentedMatrixIsWhatTheDatabaseHoldsAndNoRoleGoverns() throws Exception {
        var documented = documentedRoles();
        var stored = new TreeMap<String, Set<String>>();
        e2e.jdbc.query("""
                SELECT d.code, d.mutability, d.authority_band, d.persona, p.permission_code
                FROM access_control.role_definitions d
                JOIN access_control.role_permissions p ON p.role_id = d.role_id
                WHERE d.tenant_id IS NULL
                """, row -> {
            assertThat(row.getString("mutability")).isEqualTo("BUILTIN_FUNCTIONAL");
            assertThat(row.getString("authority_band")).isEqualTo("OPERATIONAL");
            assertThat(row.getString("persona")).isEqualTo("STAFF");
            stored.computeIfAbsent(row.getString("code"), key -> new TreeSet<>()).add(row.getString("permission_code"));
        });
        assertThat(documented).hasSize(5);
        assertThat(stored).isEqualTo(documented);

        var union = new TreeSet<String>();
        stored.values().forEach(union::addAll);
        assertThat(union).doesNotContainAnyElementsOf(GOVERNING);
        var protecting = NegativeAuthorizationMatrixE2ETest.TABLE.values().stream().map(row -> row.permission()).toList();
        assertThat(protecting).containsAll(union);

        // Every Tenant that has the governor position also has the operations position, with exactly this ceiling.
        var ceilings = e2e.jdbc.queryForList("""
                SELECT j.tenant_id, string_agg(p.permission_code, ',' ORDER BY p.permission_code COLLATE "C") AS codes
                FROM workforce.job_positions j
                JOIN workforce.job_position_permissions p ON p.tenant_id = j.tenant_id AND p.position_id = j.position_id
                WHERE j.code = 'OPERATIONS_V1' AND j.authority_band = 'OPERATIONAL'
                GROUP BY j.tenant_id
                """);
        assertThat(ceilings).hasSize(e2e.jdbc.queryForObject(
                "SELECT count(*) FROM workforce.job_positions WHERE code = 'INITIAL_GOVERNANCE_V1'", Integer.class))
                .isNotEmpty().allSatisfy(row -> assertThat(row.get("codes")).isEqualTo(String.join(",", union)));
    }

    /** The role table of the ADR: one row per role, its code and its permission codes. */
    private static Map<String, Set<String>> documentedRoles() throws Exception {
        var roles = new TreeMap<String, Set<String>>();
        var row = Pattern.compile("(?m)^\\| `([A-Z_]+)` \\| ([A-Z_, `]+) \\|$");
        var matcher = row.matcher(Files.readString(Path.of("docs", "adr", "ADR-0026-functional-staff-roles.md"),
                StandardCharsets.UTF_8).replace("\r", ""));
        while (matcher.find()) {
            roles.put(matcher.group(1), new TreeSet<>(List.of(matcher.group(2).replace("`", "").split(", "))));
        }
        return roles;
    }

    private static HashMap<String, Object> invitation(String role) throws Exception {
        var request = new HashMap<String, Object>(SeededE2E.operation());
        request.put("departmentId", operations("departments", "id"));
        request.put("positionId", operations("positions", "id"));
        request.put("initialRoleCode", role);
        return request;
    }

    private static String operations(String catalog, String field) throws Exception {
        JsonNode items = e2e.call("GET", "/administration/tenants/" + e2e.tenant("alpha") + "/workforce/" + catalog, "staff",
                null, null, 200).get("items");
        return SeededE2E.find(items, "code", "OPERATIONS_V1").get(field).asString();
    }
}
