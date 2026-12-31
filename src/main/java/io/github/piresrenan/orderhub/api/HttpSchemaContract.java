package io.github.piresrenan.orderhub.api;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.JsonSchema;
import io.swagger.v3.oas.models.media.Schema;

/** Completes reflected wire projections where Jackson extensions and owner invariants exceed annotation inference. */
final class HttpSchemaContract {
    private static final String JAVA_WHITESPACE = "\\u0009-\\u000D\\u001C-\\u0020\\u1680\\u2000-\\u2006\\u2008-\\u200A\\u2028\\u2029\\u205F\\u3000";
    private static final String CATALOG_WHITESPACE = JAVA_WHITESPACE + "\\u00A0\\u2007\\u202F";
    private static final String CODE_POINT = "(?:[\\uD800-\\uDBFF][\\uDC00-\\uDFFF]|[^\\uD800-\\uDFFF])";
    private HttpSchemaContract() {}

    /** Retains generated fields and references, tightening only verified public constraints rather than copying DTO definitions. */
    static void complete(OpenAPI api, int maxOrderItems) {
        Components schemas = api.getComponents();
        normalizedText(property(schemas, "AdministrativeNameRequest", "name"), 120, JAVA_WHITESPACE, false, false);
        for (var name : List.of("CatalogProductCreate", "CatalogProductUpdate", "CatalogCategoryCreate", "CatalogCategoryUpdate")) {
            // The application bounds raw Product/Category names before the domain strips whitespace.
            normalizedText(property(schemas, name, "name"), 160, CATALOG_WHITESPACE, false, true);
        }
        for (var name : List.of("CatalogProductCreate", "CatalogProductUpdate")) {
            normalizedText(property(schemas, name, "brand"), 120, CATALOG_WHITESPACE, true, false);
        }
        for (var name : List.of("CatalogVariantCreate", "CatalogVariantUpdate")) {
            normalizedText(property(schemas, name, "displayName"), 160, CATALOG_WHITESPACE, true, false);
        }
        var requested = new HashSet<String>();
        api.getPaths().values().forEach(path -> path.readOperations().forEach(operation -> {
            if (operation.getRequestBody() != null && operation.getRequestBody().getContent() != null) {
                operation.getRequestBody().getContent().values()
                        .forEach(media -> closeRequest(media.getSchema(), schemas, requested));
            }
        }));
        for (var name : List.of("StaffProvisioningIssuance", "ExternalIdentityLinkIssuance", "CustomerLinkIssuance")) {
            for (var outcome : List.of("Issued", "Replay")) {
                Schema<?> schema = component(schemas, name + outcome);
                requireAll(schema);
                schema.setAdditionalProperties(false);
            }
            property(schemas, name + "Issued", "credential").setDescription("One-time bearer secret; copy securely "
                    + "from the first response, never log it. Replay cannot recover it.");
            property(schemas, name + "Issued", "expiresAt").setDescription("Absolute expiry with offset; proof validity is checked after database lock acquisition.");
        }
        for (var name : List.of("AdministrativeOrganization", "AdministrativeTenant", "OrganizationTenantSummary")) {
            requireAll(component(schemas, name));
            // These records carry the status as text, so no enum is reflected and the values are named here.
            nameKnownValues(property(schemas, name, "status"), List.of("ACTIVE", "SUSPENDED"));
            property(schemas, name, "name").setDescription("Current normalized administrative name.");
        }
        for (var name : List.of("CatalogProductSummary", "CatalogVariantSummary", "ExternalIdentityAccount", "InventoryMovement", "ProductVariantAttribute")) {
            requireAll(component(schemas, name));
        }
        nullable(property(schemas, "CatalogVariantSummary", "displayName"));
        var variantName = property(schemas, "StorefrontVariant", "variantName");
        nullable(variantName);
        variantName.setDescription("Variant name; null when the Variant has none.");
        administrativeReads(schemas);
        nameTextValues(schemas);
        openResponseValues(schemas);
        openInvitationText(api);
        admitNullInList(property(schemas, "InventoryPolicyRequest", "expectedPolicy"));
        for (var name : List.of("CatalogVariantCreate", "CatalogVariantUpdate")) {
            strictText(property(schemas, name, "sku"), 64);
            strictText(property(schemas, name, "mpn"), 70);
        }
        for (var name : List.of("CatalogProductSummary", "CatalogVariantSummary")) {
            property(schemas, name, "revision").setMinimum(BigDecimal.ONE);
            property(schemas, name, "revision").setMaximum(BigDecimal.valueOf(Long.MAX_VALUE));
        }
        var key = property(schemas, "ProductVariantAttribute", "key");
        key.setMinLength(1); key.setMaxLength(64); key.setPattern("^[A-Za-z][A-Za-z0-9._-]*$");
        key.setDescription("Unique within a Variant; full key grammar, no surrounding whitespace or controls.");
        var value = property(schemas, "ProductVariantAttribute", "value");
        strictText(value, 256);
        value.setDescription("Nonblank value, at most 256 Unicode code points; no surrounding whitespace or control characters.");
        var delta = property(schemas, "InventoryMovement", "delta");
        delta.setMinimum(BigDecimal.valueOf(-9_007_199_254_740_991L));
        delta.setMaximum(BigDecimal.valueOf(9_007_199_254_740_991L));
        delta.setNot(new Schema<>()._const(0));
        delta.setDescription("Signed exact stock delta; nonzero, positive for RECEIPT. ADJUSTMENT may be negative within stock invariants.");
        property(schemas, "InventoryAdjustmentRequest", "delta").setNot(new Schema<>()._const(0));
        property(schemas, "InventoryMovement", "occurredAt").setDescription("UTC occurrence instant, persisted at microsecond precision and retained on replay.");
        property(schemas, "CreateOrderRequest", "items").setMaxItems(maxOrderItems);
        openResponseText(api, requested);
        for (Schema<?> schema : schemas.getSchemas().values()) {
            if (schema.getProperties() == null) continue;
            for (Schema<?> field : schema.getProperties().values()) {
                var pattern = field.getPattern();
                // Some regex engines allow $ before a final newline; Java matches() consumes the full value.
                if (pattern != null && pattern.startsWith("^") && pattern.endsWith("$")) {
                    field.setPattern(pattern.substring(0, pattern.length() - 1) + "(?![\\s\\S])");
                }
            }
        }
    }

    /** States what the administrative reads send: every field each time, and null where there is no value. */
    private static void administrativeReads(Components schemas) {
        for (var name : List.of("AdministeredOrganization", "AdministeredOrganizationPage",
                "AdministrativeCapabilities", "OrganizationGrantHolder", "OrganizationGrantPage", "PlatformGrantHolder",
                "PlatformGrantPage", "PlatformTenantPage", "PlatformTenantView", "TenantStaffPage", "TenantStaffMember",
                "OpenStaffProvisioningPage", "OpenStaffProvisioning", "WorkforceDepartmentPage", "WorkforceDepartment",
                "WorkforcePositionPage", "WorkforcePosition", "WorkforceRolePage", "WorkforceRole")) {
            requireAll(component(schemas, name));
        }
        for (var page : List.of("PlatformTenantPage", "AdministeredOrganizationPage", "TenantStaffPage",
                "OpenStaffProvisioningPage", "WorkforceDepartmentPage", "WorkforcePositionPage")) {
            nullable(property(schemas, page, "nextAfterId"));
        }
        for (var page : List.of("PlatformGrantPage", "OrganizationGrantPage")) {
            nullable(property(schemas, page, "nextAfterUserId"));
        }
        nullable(property(schemas, "WorkforceRolePage", "nextAfterCode"));
        nullable(property(schemas, "PlatformTenantView", "organizationId"));
        for (var field : List.of("membershipStatus", "staffSince", "staffLabel", "departmentId", "departmentName",
                "positionId", "positionTitle", "authorityBand")) {
            nullable(property(schemas, "TenantStaffMember", field));
        }
        for (var field : List.of("initialRoleCode", "staffLabel")) {
            nullable(property(schemas, "OpenStaffProvisioning", field));
        }
    }

    /** Names the values that the Platform and workforce records carry as text, so that no enum is reflected. */
    private static void nameTextValues(Components schemas) {
        nameKnownValues(property(schemas, "PlatformTenantView", "status"), List.of("ACTIVE", "SUSPENDED"));
        nameKnownValues(property(schemas, "TenantStaffMember", "staffStatus"), List.of("ACTIVE", "INACTIVE"));
        var membership = property(schemas, "TenantStaffMember", "membershipStatus");
        membership.setDescription("Tenant membership of the User; null when there is none.");
        nameKnownValues(membership, List.of("ACTIVE", "SUSPENDED", "TERMINATED"));
        property(schemas, "TenantStaffMember", "authorityBand")
                .setDescription("Band of the position; null when the Staff has no placement.");
        for (var name : List.of("TenantStaffMember", "WorkforcePosition", "WorkforceRole")) {
            nameKnownValues(property(schemas, name, "authorityBand"),
                    List.of("OPERATIONAL", "SUPERVISORY", "COORDINATION", "MANAGEMENT", "TENANT_GOVERNANCE"));
        }
        nameKnownValues(property(schemas, "OpenStaffProvisioning", "kind"), List.of("INITIAL", "STANDARD"));
    }

    /** Leaves the kinds of an invitation to the text of their field: the operation names them as a closed list. */
    private static void openInvitationText(OpenAPI api) {
        var operation = api.getPaths().get("/administration/tenants/{tenantId}/staff-provisioning").getGet();
        var closed = ", with kind INITIAL or STANDARD";
        if (!operation.getDescription().contains(closed)) {
            throw new IllegalStateException("Expected operation text is absent");
        }
        operation.setDescription(operation.getDescription().replace(closed, ""));
    }

    /**
     * Removes the length and the pattern of the text that only responses carry. They are limits of what a client
     * sends; in a response they would close the text for all of 1.x. A schema that a request also uses keeps them.
     */
    private static void openResponseText(OpenAPI api, Set<String> requested) {
        api.getComponents().getSchemas().forEach((name, schema) -> {
            if (!requested.contains("#/components/schemas/" + name)) openText(schema);
        });
        api.getPaths().values().forEach(path -> path.readOperations().forEach(operation ->
                operation.getResponses().values().stream().filter(response -> response.getContent() != null)
                        .flatMap(response -> response.getContent().values().stream())
                        .forEach(media -> openText(media.getSchema()))));
    }

    /** Removes the text limits written in one schema; a referenced schema is reached by its own name. */
    private static void openText(Schema<?> schema) {
        if (schema == null) return;
        schema.setMinLength(null);
        schema.setMaxLength(null);
        schema.setPattern(null);
        if (schema.getProperties() != null) schema.getProperties().values().forEach(HttpSchemaContract::openText);
        openText(schema.getItems());
    }

    /** Opens the response values that a later release may extend; every other list of the contract stays closed. */
    private static void openResponseValues(Components schemas) {
        // The reflected text of these two names the values as if the list were closed.
        property(schemas, "CatalogProductView", "status").setDescription("Current Product lifecycle.");
        property(schemas, "CatalogVariantView", "status").setDescription("Current Variant lifecycle.");
        for (var name : List.of("CustomerOrderSummary", "OrderResponse", "OrderViewResponse", "ReceivedOrderSummary",
                "ReceivedOrderView", "CatalogProductSummary", "CatalogProductView", "CatalogVariantSummary",
                "CatalogVariantView")) {
            openValues(property(schemas, name, "status"));
        }
        openValues(property(schemas, "InventoryMovement", "type"));
    }

    /** Describes owner normalization with code-point atoms valid in Java and ECMAScript with or without its Unicode flag. */
    private static void normalizedText(Schema<?> schema, int maximum, String whitespace, boolean rejectControls, boolean rawBound) {
        schema.setPattern(textPattern(maximum, whitespace, rejectControls, true));
        schema.setMinLength(1);
        schema.setMaxLength(rawBound ? maximum : null);
    }

    /** Keeps non-normalizing commercial identifiers/attribute values nonblank, control-free and unpadded. */
    private static void strictText(Schema<?> schema, int maximum) {
        schema.setPattern(textPattern(maximum, CATALOG_WHITESPACE, true, false));
        schema.setMinLength(1);
        schema.setMaxLength(maximum);
    }

    /** Uses an explicit surrogate-pair alternative without requiring a regex Unicode flag unavailable in OpenAPI. */
    private static String textPattern(int maximum, String whitespace, boolean rejectControls, boolean allowPadding) {
        var edge = "(?:[\\uD800-\\uDBFF][\\uDC00-\\uDFFF]|[^\\uD800-\\uDFFF" + whitespace + "])";
        var controls = rejectControls ? "(?![\\s\\S]*[\\u0000-\\u001F\\u007F-\\u009F])" : "";
        var padding = allowPadding ? "[" + whitespace + "]*" : "";
        return "^" + controls + padding + edge + "(?:" + CODE_POINT
                + "{0," + (maximum - 2) + "}" + edge + ")?" + padding + "$";
    }

    /** Closes actual request records recursively because the configured JSON parser rejects unknown fields. */
    private static void closeRequest(Schema<?> schema, Components schemas, Set<String> visited) {
        if (schema == null) return;
        if (schema.get$ref() != null) {
            var reference = schema.get$ref();
            if (reference.startsWith("#/components/schemas/") && visited.add(reference)) {
                closeRequest(component(schemas, reference.substring("#/components/schemas/".length())), schemas, visited);
            }
            return;
        }
        if (schema.getProperties() != null) {
            schema.setAdditionalProperties(false);
            schema.getProperties().values().forEach(child -> closeRequest(child, schemas, visited));
        }
        closeRequest(schema.getItems(), schemas, visited);
    }

    /** Required response fields come from the existing reflected records, never a second field inventory. */
    private static void requireAll(Schema<?> schema) {
        if (schema == null || schema.getProperties() == null) throw new IllegalStateException("Expected wire record schema is absent");
        schema.setRequired(new ArrayList<>(schema.getProperties().keySet()));
    }

    /** Fails generation on source drift instead of silently manufacturing an absent wire field. */
    private static Schema<?> property(Components schemas, String name, String field) {
        Schema<?> schema = component(schemas, name);
        if (schema == null || schema.getProperties() == null || !schema.getProperties().containsKey(field)) {
            throw new IllegalStateException("Expected wire schema property is absent: " + name + "." + field);
        }
        return schema.getProperties().get(field);
    }

    /** Reads one generated component; Swagger exposes the component map with an unparameterized value type. */
    private static Schema<?> component(Components schemas, String name) {
        return schemas.getSchemas().get(name);
    }

    /** Admits null beside the reflected text type. The order is fixed, so that the document keeps its bytes. */
    private static void nullable(Schema<?> schema) {
        if (!Set.of("string").equals(schema.getTypes())) {
            throw new IllegalStateException("Expected a text schema that does not admit null");
        }
        schema.setTypes(new LinkedHashSet<>(List.of("string", "null")));
    }

    /** Moves the values of a reflected enum from the closed list to the text, where a later release may add one. */
    private static void openValues(Schema<?> schema) {
        if (schema.getEnum() == null) {
            throw new IllegalStateException("Expected a reflected enumeration");
        }
        nameKnownValues(schema, schema.getEnum().stream().map(String::valueOf).toList());
        schema.setEnum(null);
    }

    /** Names the values that the server sends today and tells a client what to do with another one. */
    private static void nameKnownValues(Schema<?> schema, List<String> values) {
        var subject = schema.getDescription() == null ? "" : schema.getDescription() + " ";
        schema.setDescription(subject + "Known values: " + String.join(", ", values)
                + ". A later 1.x release may add one: accept a value you do not know.");
    }

    /** Adds null to the closed list of a field whose type already admits it, because a validator applies both. */
    private static void admitNullInList(Schema<?> schema) {
        if (!(schema instanceof JsonSchema json) || json.getEnum() == null || !json.getTypes().contains("null")) {
            throw new IllegalStateException("Expected a reflected enumeration that admits null");
        }
        var values = new ArrayList<Object>(json.getEnum());
        values.add(null);
        json.setEnum(values);
    }
}
