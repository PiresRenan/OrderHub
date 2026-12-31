package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Why: authorization is checked by hand per endpoint, so one forgotten check is a hole that no other test notices.
 * Covers: every operation of the stored OpenAPI contract over a real socket, with one application start and one
 * database for the whole matrix. Per operation: no token is 401; a bound identity without a verified binding is 401;
 * a valid persona without the permission, and a persona of another Tenant, get the refusal of the contract, with the
 * same body whether the target does not exist or is not theirs. The positive control proves the persona that holds
 * the permission gets past authorization, so a refusal cannot come from a malformed request.
 * Expected: the cases are generated from {@code docs/api/openapi.snapshot.json}; an operation without a row in
 * {@link #TABLE} or in {@link #EXCEPTIONS}, a row without an operation, and an exception that has become unnecessary
 * all fail. No case changes data: the content of every readable table is fingerprinted before and after each one.
 * Prevents: a new or changed operation reaching production without a negative authorization proof.
 */
class NegativeAuthorizationMatrixE2ETest {

    private static final Path SNAPSHOT = Path.of("docs", "api", "openapi.snapshot.json");
    private static final ObjectMapper JSON = new ObjectMapper();
    /** The largest request body the server reads, as {@code orderhub.http.max-request-body-bytes} sets it. */
    private static final int BODY_LIMIT = 1_048_576;

    /** Who may call an operation and how the contract refuses everyone else. */
    private enum Kind {
        /** Tenant Staff operation selected by {@code X-Tenant-Id}. */
        TENANT_STAFF,
        /** Customer operation selected by {@code X-Tenant-Id}. */
        TENANT_CUSTOMER,
        /** Tenant administration selected by the Tenant in the path. */
        TENANT_ADMIN,
        /** Platform control plane. */
        PLATFORM,
        /** Organization administration selected by the Organization in the path. */
        ORGANIZATION
    }

    /** {@code lacking} is the refusal for a valid persona without the permission: 403, or 404 where the contract conceals. */
    record Row(Kind kind, String permission, String holder, int lacking) {
        Row(Kind kind, String permission, String holder) {
            this(kind, permission, holder, 403);
        }
    }

    /** One row per operation: the kind, the permission the owner enforces and the persona that holds it. */
    static final Map<String, Row> TABLE = table();

    /** Operations that need no permission, each with the reason and the persona set that proves it. */
    private record Exemption(String reason, int status, List<String> personas, String proof) { }

    private static final Map<String, Exemption> EXCEPTIONS = exceptions();

    private static Map<String, Row> table() {
        var map = new TreeMap<String, Row>();
        for (var id : List.of("catalogProducts", "catalogProduct", "catalogCategories", "catalogCategory", "catalogVariants",
                "catalogVariant", "catalogPrice")) {
            map.put(id, new Row(Kind.TENANT_STAFF, "CATALOG_VIEW", "staff"));
        }
        for (var id : List.of("catalogCreateCategory", "catalogUpdateCategory", "catalogReparentCategory", "catalogCreateProduct",
                "catalogUpdateProduct", "catalogAssignCategories", "catalogActivateProduct", "catalogArchiveProduct",
                "catalogCreateVariant", "catalogUpdateVariant", "catalogActivateVariant", "catalogDeactivateVariant",
                "catalogArchiveVariant")) {
            map.put(id, new Row(Kind.TENANT_STAFF, "CATALOG_MANAGE", "staff"));
        }
        map.put("catalogSetPrice", new Row(Kind.TENANT_STAFF, "CATALOG_PRICE_MANAGE", "staff"));
        for (var id : List.of("inventoryListPositions", "inventoryGetPosition", "inventoryListMovements", "inventoryGetPolicy")) {
            map.put(id, new Row(Kind.TENANT_STAFF, "INVENTORY_VIEW", "staff"));
        }
        map.put("inventoryRecordReceipt", new Row(Kind.TENANT_STAFF, "INVENTORY_RECEIVE", "staff"));
        map.put("inventoryRecordAdjustment", new Row(Kind.TENANT_STAFF, "INVENTORY_ADJUST", "staff"));
        map.put("inventorySetPolicy", new Row(Kind.TENANT_STAFF, "INVENTORY_POLICY_MANAGE", "staff"));
        map.put("inventorySetSafetyStock", new Row(Kind.TENANT_STAFF, "INVENTORY_POLICY_MANAGE", "staff"));
        map.put("ordersCreate", new Row(Kind.TENANT_CUSTOMER, "CUSTOMER_ORDERS_CREATE", "customer"));
        map.put("ordersView", new Row(Kind.TENANT_CUSTOMER, "CUSTOMER_ORDERS_VIEW", "customer", 404));
        map.put("ordersList", new Row(Kind.TENANT_CUSTOMER, "CUSTOMER_ORDERS_VIEW", "customer"));
        map.put("storefrontVariants", new Row(Kind.TENANT_CUSTOMER, "CUSTOMER_CATALOG_VIEW", "customer"));
        for (var id : List.of("ordersListReceived", "ordersViewReceived")) {
            map.put(id, new Row(Kind.TENANT_ADMIN, "ORDERS_VIEW", "staff"));
        }
        map.put("identityEstablishCustomer", new Row(Kind.TENANT_ADMIN, "CUSTOMERS_MANAGE", "staff"));
        for (var id : List.of("identityViewCustomer", "identityListCustomers")) {
            map.put(id, new Row(Kind.TENANT_ADMIN, "CUSTOMERS_VIEW", "staff"));
        }
        map.put("identityListTenantStaff", new Row(Kind.TENANT_ADMIN, "TENANT_MEMBERS_VIEW", "staff"));
        for (var id : List.of("identityListOpenStaffProvisioning", "identityListWorkforceDepartments",
                "identityListWorkforcePositions", "identityListWorkforceRoles")) {
            map.put(id, new Row(Kind.TENANT_ADMIN, "TENANT_MEMBERS_MANAGE", "staff"));
        }
        for (var id : List.of("identityIssueStaffProvisioning", "identityCancelStaffProvisioning", "identitySuspendMembership",
                "identityRecoverMembership", "identityTerminateMembership", "identityIssueCustomerAccountProof",
                "identityCancelCustomerAccountProof")) {
            map.put(id, new Row(Kind.TENANT_ADMIN, "TENANT_MEMBERS_MANAGE", "staff"));
        }
        for (var id : List.of("identityIssueInitialStaffProvisioning", "identityCancelInitialStaffProvisioning",
                "platformCreateTenant", "platformSuspendTenant", "platformRecoverTenant", "platformAttachTenant",
                "platformMoveTenant", "platformDetachTenant", "platformListTenants", "platformGetTenant", "platformEstablishTenant")) {
            map.put(id, new Row(Kind.PLATFORM, "PLATFORM_TENANTS_MANAGE", "platform"));
        }
        for (var id : List.of("platformListOrganizations", "platformGetOrganization")) {
            map.put(id, new Row(Kind.PLATFORM, "PLATFORM_ORGANIZATIONS_VIEW", "platform"));
        }
        for (var id : List.of("platformCreateOrganization", "platformSuspendOrganization", "platformRecoverOrganization",
                "platformEstablishOrganization")) {
            map.put(id, new Row(Kind.PLATFORM, "PLATFORM_ORGANIZATIONS_MANAGE", "platform"));
        }
        for (var id : List.of("platformGrantOrganizationPermission", "platformRevokeOrganizationPermission",
                "platformListOrganizationGrants")) {
            map.put(id, new Row(Kind.PLATFORM, "PLATFORM_ORGANIZATION_GRANTS_MANAGE", "platform"));
        }
        for (var id : List.of("platformListPlatformGrants", "platformGrantPlatformPermission",
                "platformRevokePlatformPermission")) {
            map.put(id, new Row(Kind.PLATFORM, "PLATFORM_GRANTS_MANAGE", "platform"));
        }
        map.put("organizationListTenants", new Row(Kind.ORGANIZATION, "ORGANIZATION_TENANTS_VIEW", "org-viewer", 404));
        return map;
    }

    private static Map<String, Exemption> exceptions() {
        var map = new TreeMap<String, Exemption>();
        var self = "needs only a bound identity and acts on that identity's own data";
        map.put("storefrontCustomerAccounts", new Exemption("Needs only an active membership of the Tenant and lists "
                + "that identity's own Customer accounts", 200, List.of("staff", "alpha-member-no-role"), "GET"));
        map.put("tenantsDiscoverSelectable", new Exemption("Self-scoped discovery: " + self, 200,
                List.of("outsider", "platform"), "GET"));
        map.put("identityAdministrativeCapabilities", new Exemption("Self-scoped read: " + self, 200,
                List.of("outsider", "platform"), "GET"));
        map.put("organizationDiscoverAdministered", new Exemption("Self-scoped discovery: " + self, 200,
                List.of("outsider", "platform"), "GET"));
        map.put("identityListExternalAccounts", new Exemption("Self-scoped listing: " + self, 200,
                List.of("outsider", "platform"), "GET"));
        map.put("identityIssueExternalLinkProof", new Exemption("Self-scoped proof issuance: " + self, 200,
                List.of("outsider"), "ISSUE"));
        map.put("identityCancelExternalLinkProof", new Exemption("Self-scoped cancellation: " + self, 200,
                List.of("outsider", "platform"), "UNKNOWN_TARGET"));
        map.put("identityUnlinkExternalAccount", new Exemption("Self-scoped unlinking: " + self, 200,
                List.of("outsider", "platform"), "UNKNOWN_TARGET"));
        map.put("identityConsumeCustomerAccountProof", new Exemption(
                "The one-time credential is the authority; an unknown credential gets one uniform refusal", 403,
                List.of("outsider", "platform", "staff"), "UNKNOWN_CREDENTIAL"));
        map.put("identityBootstrapStaff", new Exemption(
                "Bootstrap route: a verified identity without a binding plus the one-time credential, which is the authority",
                403, List.of("unbound", "outsider", "staff"), "UNKNOWN_CREDENTIAL"));
        map.put("identityBootstrapExternalLink", new Exemption(
                "Bootstrap route: a verified identity without a binding plus the one-time credential, which is the authority",
                403, List.of("unbound", "outsider", "staff"), "UNKNOWN_CREDENTIAL"));
        return map;
    }

    private record Operation(String id, String method, String path, JsonNode node) {

        boolean declares(int status) {
            return node.path("responses").has(Integer.toString(status));
        }

        boolean hasHeader(String name) {
            for (var parameter : node.path("parameters")) {
                if ("header".equals(parameter.path("in").asString()) && name.equals(parameter.path("name").asString())) {
                    return true;
                }
            }
            return false;
        }

        List<String> pathParameters() {
            var names = new ArrayList<String>();
            for (var parameter : node.path("parameters")) {
                if ("path".equals(parameter.path("in").asString())) {
                    names.add(parameter.path("name").asString());
                }
            }
            return names;
        }

        /** The query parameters without which the request is malformed. */
        List<String> requiredQueryParameters() {
            var names = new ArrayList<String>();
            for (var parameter : node.path("parameters")) {
                if ("query".equals(parameter.path("in").asString()) && parameter.path("required").asBoolean(false)) {
                    names.add(parameter.path("name").asString());
                }
            }
            return names;
        }

        boolean hasBody() {
            return node.has("requestBody");
        }

        boolean bootstrap() {
            return path.startsWith("/identity/bootstrap/");
        }
    }

    /** What one request returned. */
    private record Answer(int status, String body, String contentType, String challenge) { }

    private static SeededE2E e2e;
    private static JsonNode contract;
    private static List<Operation> operations;
    private static final Map<String, String> TOKENS = new HashMap<>();
    private static String previousStaffTtl;

    @BeforeAll
    static void start() throws Exception {
        contract = JSON.readTree(Files.readString(SNAPSHOT, StandardCharsets.UTF_8));
        operations = operations(contract);
        previousStaffTtl = System.getProperty(StaffTtl.KEY);
        System.setProperty(StaffTtl.KEY, "1s");
        e2e = SeededE2E.start();
    }

    @AfterAll
    static void stop() {
        if (e2e != null) {
            e2e.close();
        }
        if (previousStaffTtl == null) {
            System.clearProperty(StaffTtl.KEY);
        } else {
            System.setProperty(StaffTtl.KEY, previousStaffTtl);
        }
    }

    /** The property that sets how long a Staff provisioning credential lives, shortened for the expiry proof. */
    private static final class StaffTtl {
        static final String KEY = "orderhub.workforce.staff-provisioning.intent-ttl";
    }

    private static List<Operation> operations(JsonNode document) {
        var list = new ArrayList<Operation>();
        for (var entry : document.get("paths").properties()) {
            for (var method : entry.getValue().properties()) {
                list.add(new Operation(method.getValue().get("operationId").asString(), method.getKey().toUpperCase(),
                        entry.getKey(), method.getValue()));
            }
        }
        return list;
    }

    @Test
    void everyOperationOfTheStoredContractHasExactlyOneRowOrOneException() {
        // Why: a new operation must not reach production without a negative authorization proof.
        // Covers: the operations of the stored contract against the table and the exception list.
        // Prevents: an operation without a row, a row without an operation, and an operation in both lists.
        var served = new TreeSet<String>();
        operations.forEach(operation -> served.add(operation.id()));
        var rows = new TreeSet<>(TABLE.keySet());
        var exceptions = new TreeSet<>(EXCEPTIONS.keySet());

        assertThat(served).as("operations of the contract").hasSize(85);
        var missing = new TreeSet<>(served);
        missing.removeAll(rows);
        missing.removeAll(exceptions);
        assertThat(missing).as("operations with neither a row nor an exception").isEmpty();
        var orphans = new TreeSet<>(rows);
        orphans.addAll(exceptions);
        orphans.removeAll(served);
        assertThat(orphans).as("rows or exceptions without an operation").isEmpty();
        var both = new TreeSet<>(rows);
        both.retainAll(exceptions);
        assertThat(both).as("operations in both lists").isEmpty();
        EXCEPTIONS.forEach((id, exception) -> assertThat(exception.reason()).as(id).isNotBlank());
        TABLE.forEach((id, row) -> assertThat(PermissionCode.valueOf(row.permission())).as(id).isNotNull());
    }

    @Test
    void everyRefusalIsTheOneTheContractDeclaresAndNothingIsChanged() throws Exception {
        // Why: each operation must refuse the caller who lacks the permission, whoever else is asking.
        // Covers: no token, unbound identity, persona without the permission, persona of another Tenant and another
        // resource owner, plus a positive control that the holder of the permission gets past authorization.
        // Prevents: a missing or misplaced authorization call, a refusal that differs between "absent" and "not yours",
        // a refusal that is really a malformed request, and a refused case that still writes.
        var failures = new ArrayList<String>();
        var cases = 0;
        for (var operation : operations) {
            var row = TABLE.get(operation.id());
            if (row == null) {
                continue;
            }
            var counts = new int[1];
            try {
                matrix(operation, row, failures, counts);
            } catch (RuntimeException | java.io.IOException failure) {
                failures.add(operation.id() + ": " + failure);
            }
            cases += counts[0];
        }
        assertThat(cases).as("generated cases").isGreaterThan(200);
        assertThat(failures).as("authorization matrix failures").isEmpty();
    }

    @Test
    void everyExceptionIsStillNeeded() throws Exception {
        // Why: an exception that no longer holds hides an operation that now has a permission.
        // Covers: each exception against its own proof, with callers that hold no permission anywhere.
        // Prevents: a stale exception silently excluding an operation from the matrix.
        var failures = new ArrayList<String>();
        for (var operation : operations) {
            var exception = EXCEPTIONS.get(operation.id());
            if (exception == null) {
                continue;
            }
            Answer first = null;
            for (var persona : exception.personas()) {
                var answer = send(operation, persona, "alpha", exception.proof(), null);
                if (answer.status() != exception.status()) {
                    failures.add(operation.id() + " as " + persona + ": expected " + exception.status() + " but was "
                            + answer.status() + " - the exception may no longer be needed");
                }
                if ("UNKNOWN_CREDENTIAL".equals(exception.proof())) {
                    if (first == null) {
                        first = answer;
                    } else if (!first.body().equals(answer.body())) {
                        failures.add(operation.id() + " as " + persona + ": the refusal differs between callers");
                    }
                }
            }
            var anonymous = send(operation, null, "alpha", exception.proof(), null);
            var code = operation.bootstrap() ? "bootstrap-authentication-required" : "authentication-required";
            if (anonymous.status() != 401 || !anonymous.body().contains("\"code\":\"" + code + "\"")) {
                failures.add(operation.id() + " without a token: expected 401 " + code + " but was " + anonymous.status());
            }
        }
        assertThat(failures).as("exception failures").isEmpty();
    }

    @Test
    void anExpiredCredentialGetsTheSameRefusalAsAnUnknownOne() throws Exception {
        // Why: telling an expired credential from an unknown one would let a caller probe which credentials existed.
        // Covers: a Staff provisioning credential issued with a one-second life, used after it expired, against a
        // credential that never existed, through the real bootstrap route.
        // Prevents: a distinct status or body for the expired case.
        var path = "/administration/tenants/" + e2e.tenant("alpha") + "/staff-provisioning";
        var request = new HashMap<String, Object>(SeededE2E.operation());
        request.put("departmentId", departmentOfSeed());
        request.put("positionId", positionOfSeed());
        var issued = e2e.read(e2e.raw("POST", path, token("staff"), null, request, null), 200);
        var credential = issued.get("credential").asString();
        var expiresAt = java.time.Instant.parse(issued.get("expiresAt").asString());
        var until = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
        while (java.time.Instant.now().isBefore(expiresAt.plusMillis(500)) && System.nanoTime() < until) {
            Thread.sleep(100);
        }
        assertThat(java.time.Instant.now()).as("the credential has expired").isAfter(expiresAt);

        var expired = e2e.raw("POST", "/identity/bootstrap/staff", token("unbound"), null, Map.of("credential", credential), null);
        var unknown = e2e.raw("POST", "/identity/bootstrap/staff", token("unbound"), null,
                Map.of("credential", "A".repeat(credential.length())), null);

        assertThat(expired.statusCode()).isEqualTo(403);
        assertThat(unknown.statusCode()).isEqualTo(403);
        assertThat(expired.body()).isEqualTo(unknown.body());
    }

    @Test
    void aRequestBodyCountedInBytesIsRefusedWith413EvenWithoutContentLength() throws Exception {
        // Why: the server must not read an unbounded body, and a missing Content-Length must not hide its size.
        // Covers: one byte over the limit with a declared length and as a chunked stream, exactly the limit, an endless
        // stream, and an oversized body without a token.
        // Prevents: reading what is already too large, trusting a missing header, and 413 before authentication.
        var limit = BODY_LIMIT;
        var staff = token("staff");
        var url = e2e.app + "/catalog/products";
        var client = java.net.http.HttpClient.newHttpClient();
        var tenant = e2e.tenant("alpha");

        var declared = send(client, url, staff, tenant, java.net.http.HttpRequest.BodyPublishers.ofByteArray(filler(limit + 1)));
        var chunked = send(client, url, staff, tenant, java.net.http.HttpRequest.BodyPublishers.ofInputStream(
                () -> new java.io.ByteArrayInputStream(filler(limit + 1))));
        var endless = send(client, url, staff, tenant, java.net.http.HttpRequest.BodyPublishers.ofInputStream(
                () -> new java.io.InputStream() {
                    @Override
                    public int read() {
                        return 'a';
                    }
                }));
        var exact = send(client, url, staff, tenant, java.net.http.HttpRequest.BodyPublishers.ofInputStream(
                () -> new java.io.ByteArrayInputStream(filler(limit))));
        var anonymous = send(client, url, null, tenant, java.net.http.HttpRequest.BodyPublishers.ofInputStream(
                () -> new java.io.ByteArrayInputStream(filler(limit + 1))));

        for (var refused : List.of(declared, chunked, endless)) {
            assertThat(refused.statusCode()).isEqualTo(413);
            assertThat(refused.body()).contains("\"code\":\"REQUEST_TOO_LARGE\"");
        }
        assertThat(exact.statusCode()).as("a body of exactly the limit reaches the controller").isEqualTo(400);
        assertThat(anonymous.statusCode()).as("no token is refused before the body is read").isEqualTo(401);
    }

    @Test
    void everyOperationWithABodyRefusesATooLargeOneAsTheContractDeclares() throws Exception {
        // Why: one filter limits the body of every operation, so every operation with a body can answer 413.
        // Covers: each of those operations of the stored contract over a real socket, with a body above the limit;
        // SeededE2E compares each answer with the contract, and no case changes data.
        // Prevents: a client that meets a 413 the contract does not declare, today or in a new operation (#41).
        var failures = new ArrayList<String>();
        var sent = 0;
        for (var operation : operations) {
            if (operation.hasBody()) {
                sent++;
                refused(failures, operation, "with a body above the limit", "OVERSIZED_BODY", null, null, 413,
                        "REQUEST_TOO_LARGE");
            }
        }
        assertThat(sent).as("operations with a body").isEqualTo(32);
        assertThat(failures).as("answers to a body above the limit").isEmpty();
    }

    @Test
    void aMissingQueryParameterIsRefusedAsTheContractDeclares() throws Exception {
        // Why: the framework answers a missing parameter on its own, without the type and the code of every other
        // refusal, so a client could not tell what it did wrong.
        // Covers: each required query parameter of the stored contract, left out one at a time over a real socket by a
        // caller who may use the operation; SeededE2E compares each answer with the contract, and no case changes data.
        // Prevents: a refusal without its type and code, today or in a new operation (#41).
        var failures = new ArrayList<String>();
        var omissions = 0;
        for (var operation : operations) {
            for (var name : operation.requiredQueryParameters()) {
                omissions++;
                refused(failures, operation, "without " + name, "VALID_BODY", null, name, 400,
                        "REQUEST_BINDING_FAILED");
            }
        }
        assertThat(omissions).as("required query parameters of the contract").isPositive();
        assertThat(failures).as("answers to a missing query parameter").isEmpty();
    }

    @Test
    void aBlankValueInThePathIsRefusedAsTheContractDeclares() throws Exception {
        // Why: a blank identifier converts to no value at all, and the framework answers that on its own, without the
        // type and the code of every other refusal.
        // Covers: each path parameter of each operation of the stored contract, blank one at a time over a real socket,
        // by a caller who may use the operation; SeededE2E compares each answer with the contract.
        // Prevents: a refusal without its type and code, and a module that changes the code it uses today (#41).
        var failures = new ArrayList<String>();
        var cases = 0;
        for (var operation : operations) {
            for (var name : operation.pathParameters()) {
                cases++;
                refused(failures, operation, "with a blank " + name, "VALID_BODY", Map.of(name, " "), null, 400,
                        codeOfABlankValue(operation, name));
            }
        }
        assertThat(cases).as("path parameters of the contract").isPositive();
        assertThat(failures).as("answers to a blank value in the path").isEmpty();
    }

    /**
     * The code with which each module refuses a blank value in the path. A currency, a permission code and an
     * identifier that the client chooses are text for the controller, which refuses them itself.
     */
    private static String codeOfABlankValue(Operation operation, String name) {
        var text = List.of("currency", "permissionCode").contains(name)
                || List.of("platformEstablishTenant tenantId", "platformEstablishOrganization organizationId",
                        "identityEstablishCustomer customerId").contains(operation.id() + " " + name);
        return switch (operation.path().split("/")[1]) {
            case "orders" -> "REQUEST_BINDING_FAILED";
            case "catalog" -> text ? "invalid-catalog-request" : "catalog-request-rejected";
            case "inventory" -> "inventory-request-rejected";
            case "platform", "organizations" ->
                text ? "invalid-administration-request" : "administration-request-rejected";
            case "administration", "identity", "tenants" ->
                text ? "invalid-identity-lifecycle-request" : "identity-lifecycle-request-rejected";
            default -> throw new IllegalStateException("No code for a blank value in " + operation.path()
                    + ": add it to codeOfABlankValue");
        };
    }

    /**
     * Sends a malformed request as a caller who may use the operation, and collects each way in which the answer is
     * not the expected refusal or not one the contract declares.
     */
    private void refused(List<String> failures, Operation operation, String defect, String proof,
            Map<String, String> override, String omitted, int status, String code) throws Exception {
        var row = TABLE.get(operation.id());
        var persona = row != null ? row.holder() : EXCEPTIONS.get(operation.id()).personas().getFirst();
        var label = operation.id() + " " + defect;
        try {
            var answer = send(operation, persona, "alpha", proof, override, omitted);
            expect(failures, label, answer.status(), status);
            if (!answer.body().contains("\"code\":\"" + code + "\"")) {
                failures.add(label + ": the code is not " + code);
            }
        } catch (AssertionError undeclared) {
            failures.add(label + ": " + undeclared.getMessage());
        }
    }

    @Test
    void aMultipartRequestIsAnsweredLikeAnyOtherThatIsNotJson() throws Exception {
        // Why: the API takes JSON only, so nothing may take a request apart before its operation is known: a mistake of
        // the client would be answered as a failure of the server.
        // Covers: multipart with and without a boundary, over a real socket, on ordersCreate (the shared handler), on
        // platformEstablishTenant (the handler of a module) and on catalogProducts, a read that ignores the body. Each
        // answer is compared with the contract.
        // Prevents: a 500 for a media type that the operation does not take (#41).
        var expected = Map.of("ordersCreate", "415 UNSUPPORTED_MEDIA_TYPE",
                "platformEstablishTenant", "415 administration-request-rejected", "catalogProducts", "200");
        for (var type : List.of("multipart/form-data", "multipart/form-data; boundary=x")) {
            var answers = Map.of("ordersCreate", multipart("POST", "/orders", "customer", type),
                    "platformEstablishTenant",
                    multipart("PUT", "/platform/tenants/" + UUID.randomUUID(), "platform", type),
                    "catalogProducts", multipart("GET", "/catalog/products", "staff", type));
            assertThat(answers).as(type).isEqualTo(expected);
        }
    }

    /** Sends one part as {@code type} and compares the answer with the contract; returns its status and its code. */
    private String multipart(String method, String path, String persona, String type) throws Exception {
        var part = "--x\r\nContent-Disposition: form-data; name=\"f\"\r\n\r\nv\r\n--x--\r\n";
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(e2e.app + path))
                .timeout(java.time.Duration.ofSeconds(15)).header("Authorization", "Bearer " + token(persona))
                .header("X-Tenant-Id", e2e.tenant("alpha")).header("Content-Type", type)
                .method(method, java.net.http.HttpRequest.BodyPublishers.ofString(part)).build();
        var response = java.net.http.HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        new ContractConformance(contract).check(response);
        return (response.statusCode() + " " + JSON.readTree(response.body()).path("code").asString("")).strip();
    }

    @Test
    void withoutATokenTheServerNeverWaitsForABody() throws Exception {
        // Why: a component that reads the body before the token is checked lets anyone fill the memory of the server.
        // Covers: every method with a body, as a form, as parts and as JSON, that announces one megabyte or one gigabyte
        // and sends three bytes. A server that reads first waits for the rest instead of answering.
        // Prevents: a filter of the framework that reads a body nobody has authorized.
        var app = java.net.URI.create(e2e.app);
        var waited = new ArrayList<String>();
        for (var method : List.of("POST", "PUT", "PATCH", "DELETE")) {
            for (var type : List.of("application/x-www-form-urlencoded", "multipart/form-data; boundary=x", "application/json")) {
                for (var announced : List.of("1000000", "1073741824")) {
                    try (var socket = new java.net.Socket(app.getHost(), app.getPort())) {
                        socket.setSoTimeout(3_000);
                        socket.getOutputStream().write((method + " /orders HTTP/1.1\r\nHost: " + app.getAuthority()
                                + "\r\nContent-Type: " + type + "\r\nContent-Length: " + announced + "\r\n\r\na=b")
                                .getBytes(StandardCharsets.US_ASCII));
                        socket.getOutputStream().flush();
                        var answer = new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(),
                                StandardCharsets.US_ASCII)).readLine();
                        assertThat(answer).as("%s %s %s", method, type, announced).startsWith("HTTP/1.1 401");
                    } catch (java.net.SocketTimeoutException noAnswer) {
                        waited.add(method + " " + type + " " + announced);
                    }
                }
            }
        }
        assertThat(waited).as("requests without a token whose body the server waited for").isEmpty();
    }

    private static byte[] filler(int size) {
        var bytes = new byte[size];
        java.util.Arrays.fill(bytes, (byte) ' ');
        bytes[0] = '{';
        bytes[size - 1] = '}';
        return bytes;
    }

    private static HttpResponse<String> send(java.net.http.HttpClient client, String url, String bearer, String tenant,
            java.net.http.HttpRequest.BodyPublisher body) throws Exception {
        var builder = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url)).timeout(java.time.Duration.ofSeconds(15))
                .header("Content-Type", "application/json").header("X-Tenant-Id", tenant);
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        return client.send(builder.POST(body).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String departmentOfSeed() {
        return e2e.placement("alpha").get("departmentId").asString();
    }

    private static String positionOfSeed() {
        return e2e.placement("alpha").get("positionId").asString();
    }

    // ---- the matrix ---------------------------------------------------------------------------------------------

    private void matrix(Operation operation, Row row, List<String> failures, int[] counts) throws Exception {
        var id = operation.id();
        var tenant = "alpha";

        // Positive control: the holder passes authorization, so the refusals below cannot be a malformed request.
        if ("GET".equals(operation.method())) {
            var control = send(operation, row.holder(), tenant, "VALID_BODY", null);
            counts[0]++;
            expectNot(failures, id + " holder " + row.holder() + " control", control.status(), 401, 403);
        } else if (operation.hasBody()) {
            var control = send(operation, row.holder(), tenant, "EMPTY_BODY", null);
            counts[0]++;
            expect(failures, id + " holder " + row.holder() + " control with an empty body", control.status(), 400);
        }

        // 401: no token, and a verified identity that was never bound to a user.
        var anonymous = checked(failures, counts, operation, "no token", null, tenant, 401);
        if (!"Bearer".equals(anonymous.challenge())) {
            failures.add(id + " no token: missing Bearer challenge");
        }
        if (!anonymous.body().contains("\"code\":\"authentication-required\"")) {
            failures.add(id + " no token: unexpected body " + abbreviated(anonymous.body()));
        }
        checked(failures, counts, operation, "unbound identity", "unbound", tenant, 401);

        // Valid personas that lack the permission: the refusal of the contract, and a concealing refusal must equal "absent".
        var lacking = switch (row.kind()) {
            case TENANT_STAFF, TENANT_ADMIN -> List.of("alpha-member-no-role", "customer", "outsider");
            case TENANT_CUSTOMER -> List.of("alpha-member-no-role", "outsider");
            case PLATFORM -> List.of("staff", "outsider", "org-viewer");
            case ORGANIZATION -> List.of("staff", "outsider", "platform");
        };
        var concealed = concealedParameter(operation);
        for (var persona : lacking) {
            // A bound identity with no membership in the Tenant is refused at the Tenant boundary, before any permission.
            var tenantBoundary = "outsider".equals(persona) && row.kind() != Kind.PLATFORM && row.kind() != Kind.ORGANIZATION;
            var expected = tenantBoundary ? 403 : row.lacking();
            var answer = checked(failures, counts, operation, "without the permission as " + persona, persona, tenant, expected);
            if (expected == 404 && concealed != null) {
                var absent = send(operation, persona, tenant, "VALID_BODY", Map.of(concealed, UUID.randomUUID().toString()));
                counts[0]++;
                sameAnswer(failures, id + " without the permission as " + persona + " versus an absent target", answer, absent);
            }
        }

        // A persona of another Tenant: the refusal of the contract, indistinguishable from a Tenant that does not exist.
        if (row.kind() == Kind.ORGANIZATION) {
            var foreign = send(operation, "org-viewer", tenant, "VALID_BODY", Map.of("organizationId", e2e.organization("south")));
            var absent = send(operation, "org-viewer", tenant, "VALID_BODY", Map.of("organizationId", UUID.randomUUID().toString()));
            counts[0] += 2;
            expect(failures, id + " another Organization", foreign.status(), row.lacking());
            sameAnswer(failures, id + " another Organization versus an absent one", foreign, absent);
        } else {
            var persona = switch (row.kind()) {
                case TENANT_CUSTOMER -> "beta-customer";
                default -> "beta-admin";
            };
            var foreign = checked(failures, counts, operation, "another Tenant as " + persona, persona, tenant, 403);
            if (row.kind() != Kind.PLATFORM) {
                var override = row.kind() == Kind.TENANT_ADMIN ? Map.of("tenantId", UUID.randomUUID().toString())
                        : Map.of("X-Tenant-Id", UUID.randomUUID().toString());
                var absent = send(operation, persona, tenant, "VALID_BODY", override);
                counts[0]++;
                sameAnswer(failures, id + " another Tenant versus a Tenant that does not exist", foreign, absent);
            }
        }

        // A resource of this Tenant addressed from another Tenant: "not yours" and "does not exist" are one answer.
        var resource = resourceParameter(operation);
        if (row.kind() == Kind.TENANT_STAFF && resource != null) {
            var notYours = send(operation, "beta-admin", "beta", "VALID_BODY", null);
            var absent = send(operation, "beta-admin", "beta", "VALID_BODY", Map.of(resource, UUID.randomUUID().toString()));
            counts[0] += 2;
            expect(failures, id + " resource of another Tenant", notYours.status(), 404);
            sameAnswer(failures, id + " resource of another Tenant versus an absent one", notYours, absent);
        }
        if (row.kind() == Kind.TENANT_CUSTOMER && "ordersView".equals(id)) {
            var sibling = send(operation, "alpha-customer-2", tenant, "VALID_BODY", null);
            var absent = send(operation, "alpha-customer-2", tenant, "VALID_BODY", Map.of("orderId", UUID.randomUUID().toString()));
            var otherTenant = send(operation, "beta-customer", "beta", "VALID_BODY", null);
            counts[0] += 3;
            expect(failures, id + " order of another Customer", sibling.status(), 404);
            sameAnswer(failures, id + " order of another Customer versus an absent one", sibling, absent);
            expect(failures, id + " order of another Tenant", otherTenant.status(), 404);
        }

        // The contract must declare the refusal that was observed.
        if (!operation.declares(row.lacking())) {
            failures.add(id + ": the contract does not declare " + row.lacking());
        }
    }

    private static void sameAnswer(List<String> failures, String label, Answer first, Answer second) {
        if (first.status() != second.status() || !first.body().equals(second.body())) {
            failures.add(label + ": " + first.status() + " " + abbreviated(first.body()) + " vs " + second.status() + " "
                    + abbreviated(second.body()));
        }
    }

    /** The path parameter that names the target a concealing refusal hides. */
    private static String concealedParameter(Operation operation) {
        for (var name : operation.pathParameters()) {
            if (List.of("orderId", "organizationId").contains(name)) {
                return name;
            }
        }
        return null;
    }

    /** Runs one refused case, compares the status and proves that no table changed. */
    private Answer checked(List<String> failures, int[] counts, Operation operation, String label, String persona,
            String tenant, int expected) throws Exception {
        var answer = send(operation, persona, tenant, "VALID_BODY", null);
        counts[0]++;
        expect(failures, operation.id() + " " + label, answer.status(), expected);
        if (answer.status() == expected && expected != 401 && !answer.contentType().startsWith("application/problem+json")) {
            failures.add(operation.id() + " " + label + ": not a problem document: " + answer.contentType());
        }
        if (answer.status() == expected && expected != 401 && expected >= 400 && !answer.body().contains("\"code\":")) {
            failures.add(operation.id() + " " + label + ": refusal without a code");
        }
        return answer;
    }

    private static void expect(List<String> failures, String label, int actual, int expected) {
        if (actual != expected) {
            failures.add(label + ": expected " + expected + " but was " + actual);
        }
    }

    private static void expectNot(List<String> failures, String label, int actual, int... refused) {
        for (var status : refused) {
            if (actual == status) {
                failures.add(label + ": must not be " + status);
            }
        }
    }

    private static String abbreviated(String body) {
        return body.length() <= 160 ? body : body.substring(0, 160) + "...";
    }

    /** The path parameter that names a resource owned by a Tenant, when the operation has one. */
    private static String resourceParameter(Operation operation) {
        for (var name : operation.pathParameters()) {
            if (List.of("id", "productId", "variantId", "orderId").contains(name)) {
                return name;
            }
        }
        return null;
    }

    // ---- requests -----------------------------------------------------------------------------------------------

    /**
     * Sends one request and verifies that no readable table changed. {@code proof} selects the body: a valid one built from
     * the contract, an empty one, a valid body for an unknown target, a credential that was never issued, or a body
     * above the size limit.
     */
    private Answer send(Operation operation, String persona, String tenantKey, String proof, Map<String, String> override)
            throws Exception {
        return send(operation, persona, tenantKey, proof, override, null);
    }

    /** The same request without the query parameter {@code omitted}; null leaves none out. */
    private Answer send(Operation operation, String persona, String tenantKey, String proof,
            Map<String, String> override, String omitted) throws Exception {
        var before = fingerprint();
        var values = new HashMap<String, String>();
        for (var name : operation.pathParameters()) {
            values.put(name, pathValue(operation, name));
        }
        if ("UNKNOWN_TARGET".equals(proof)) {
            for (var name : operation.pathParameters()) {
                values.put(name, UUID.randomUUID().toString());
            }
        }
        if (override != null) {
            override.forEach((name, value) -> {
                if (!"X-Tenant-Id".equals(name)) {
                    values.put(name, value);
                }
            });
        }
        var path = operation.path();
        for (var entry : values.entrySet()) {
            path = path.replace("{" + entry.getKey() + "}",
                    URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8).replace("+", "%20"));
        }
        // Without a required query parameter the request would be refused as malformed.
        var separator = "?";
        for (var name : operation.requiredQueryParameters()) {
            if (!name.equals(omitted)) {
                path += separator + name + "=" + queryValue(operation, name);
                separator = "&";
            }
        }
        Object body = null;
        if (operation.hasBody()) {
            body = switch (proof) {
                case "EMPTY_BODY" -> Map.of();
                case "OVERSIZED_BODY" -> Map.of("filler", " ".repeat(BODY_LIMIT));
                case "UNKNOWN_CREDENTIAL" -> Map.of("credential", "Z".repeat(43));
                default -> sample(operation.node().at("/requestBody/content/application~1json/schema"));
            };
        }
        var tenant = operation.hasHeader("X-Tenant-Id")
                ? (override != null && override.containsKey("X-Tenant-Id") ? override.get("X-Tenant-Id") : e2e.tenant(tenantKey)) : null;
        var idempotency = operation.hasHeader("Idempotency-Key") ? "matrix-" + UUID.randomUUID() : null;
        var response = e2e.raw(operation.method(), path, persona == null ? null : token(persona), tenant, body, idempotency);
        if (!"ISSUE".equals(proof)) {
            var after = fingerprint();
            var changed = new TreeSet<String>();
            after.forEach((table, hash) -> {
                if (!hash.equals(before.get(table))) {
                    changed.add(table);
                }
            });
            if (!changed.isEmpty()) {
                throw new IllegalStateException(operation.method() + " " + operation.path() + " as " + persona
                        + " changed data in " + changed);
            }
        }
        return answer(response);
    }

    private static Answer answer(HttpResponse<String> response) {
        return new Answer(response.statusCode(), response.body(),
                response.headers().firstValue("Content-Type").orElse(""),
                response.headers().firstValue("WWW-Authenticate").orElse(""));
    }

    private String token(String persona) throws Exception {
        var cached = TOKENS.get(persona);
        if (cached == null) {
            cached = e2e.token(persona);
            TOKENS.put(persona, cached);
        }
        return cached;
    }

    /** The value of a path parameter, taken from the seeded Tenant "alpha" and Organization "north". */
    private static String pathValue(Operation operation, String name) {
        var path = operation.path();
        return switch (name) {
            case "tenantId" -> e2e.tenant("alpha");
            case "organizationId", "expectedOrganizationId", "expectedSourceOrganizationId" -> e2e.organization("north");
            case "userId", "subjectId" -> e2e.user("alpha-member-no-role");
            case "customerId" -> e2e.customer("alpha-linked");
            case "permissionCode" -> path.startsWith("/platform/administrative-grants")
                    ? "PLATFORM_TENANTS_MANAGE" : "ORGANIZATION_TENANTS_VIEW";
            case "currency" -> "BRL";
            case "productId" -> e2e.product("alpha", "paper-ream");
            case "variantId" -> e2e.variant("alpha", "PAPER-A4");
            case "orderId" -> e2e.seededOrder("alpha-single-item").get("orderId").asString();
            case "id" -> path.startsWith("/catalog/categories") ? e2e.category("alpha", "office")
                    : path.startsWith("/catalog/products") ? e2e.product("alpha", "paper-ream")
                    : e2e.variant("alpha", "PAPER-A4");
            case "proofId", "intentId", "bindingId" -> UUID.randomUUID().toString();
            default -> throw new IllegalStateException("No value for path parameter " + name + " of " + operation.id()
                    + ": add it to pathValue");
        };
    }

    /** The value of a required query parameter, taken from the seeded Tenant "alpha". */
    private static String queryValue(Operation operation, String name) {
        return switch (name) {
            case "customerId" -> e2e.customer("alpha-linked");
            case "currency" -> "BRL";
            default -> throw new IllegalStateException("No value for query parameter " + name + " of " + operation.id()
                    + ": add it to queryValue");
        };
    }

    /** A minimal valid instance of a schema of the stored contract: the required members only. */
    private Object sample(JsonNode schema) {
        schema = resolve(schema);
        var type = typeOf(schema);
        if (schema.has("enum")) {
            return schema.get("enum").get(0).asString();
        }
        switch (type) {
            case "object" -> {
                var object = new LinkedHashMap<String, Object>();
                for (var required : schema.path("required")) {
                    var name = required.asString();
                    object.put(name, sample(schema.path("properties").get(name)));
                }
                return object;
            }
            case "array" -> {
                var items = new ArrayList<Object>();
                if (schema.path("minItems").asInt(0) > 0 || schema.path("items").path("$ref").isString()
                        || "object".equals(typeOf(resolve(schema.path("items"))))) {
                    items.add(sample(schema.path("items")));
                }
                return items;
            }
            case "string" -> {
                var format = schema.path("format").asString("");
                if ("uuid".equals(format)) {
                    return UUID.randomUUID().toString();
                }
                if ("password".equals(format)) {
                    return "Z".repeat(Math.max(43, schema.path("minLength").asInt(0)));
                }
                if (schema.has("pattern")) {
                    var pattern = java.util.regex.Pattern.compile(schema.get("pattern").asString());
                    for (var candidate : List.of("REASON", "A", "a", "0", "aa")) {
                        if (pattern.matcher(candidate).matches()) {
                            return candidate;
                        }
                    }
                    throw new IllegalStateException("No sample string for the pattern " + schema.get("pattern").asString());
                }
                return "a".repeat(Math.max(2, schema.path("minLength").asInt(0)));
            }
            case "integer", "number" -> {
                return Math.max(1L, schema.path("minimum").asLong(1));
            }
            case "boolean" -> {
                return Boolean.FALSE;
            }
            default -> throw new IllegalStateException("No sample for schema type " + type);
        }
    }

    private JsonNode resolve(JsonNode schema) {
        while (schema.has("$ref")) {
            var name = schema.get("$ref").asString();
            schema = contract.at("/" + name.substring(2));
        }
        return schema;
    }

    /** The first non-null type of a schema; an object when only properties are described. */
    private static String typeOf(JsonNode schema) {
        var type = schema.path("type");
        if (type.isArray()) {
            for (var candidate : type) {
                if (!"null".equals(candidate.asString())) {
                    return candidate.asString();
                }
            }
        }
        if (type.isString()) {
            return type.asString();
        }
        return schema.has("properties") ? "object" : "string";
    }

    // ---- the data guard -----------------------------------------------------------------------------------------

    /** The content of every table the application can read, hashed row by row, keyed by table name. */
    private static Map<String, String> fingerprint() {
        var result = new TreeMap<String, String>();
        e2e.jdbc.query("""
                SELECT n.nspname || '.' || c.relname AS name,
                       (xpath('/row/h/text()', query_to_xml(format(
                           'SELECT md5(coalesce(string_agg(t::text, '','' ORDER BY t::text), '''')) AS h FROM %I.%I t',
                           n.nspname, c.relname), false, true, '')))[1]::text AS hash
                  FROM pg_class c
                  JOIN pg_namespace n ON n.oid = c.relnamespace
                 WHERE c.relkind IN ('r', 'p')
                   AND n.nspname NOT IN ('pg_catalog', 'information_schema')
                   AND NOT c.relispartition
                   AND has_table_privilege(c.oid, 'SELECT')
                 ORDER BY 1
                """, resultSet -> {
            result.put(resultSet.getString("name"), resultSet.getString("hash"));
        });
        return result;
    }
}
