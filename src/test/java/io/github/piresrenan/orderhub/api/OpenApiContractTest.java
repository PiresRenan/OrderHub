package io.github.piresrenan.orderhub.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.test.context.TestPropertySource;

import io.github.piresrenan.orderhub.authorization.domain.model.AuthorityBand;
import io.github.piresrenan.orderhub.catalog.domain.model.ProductStatus;
import io.github.piresrenan.orderhub.catalog.domain.model.ProductVariantStatus;
import io.github.piresrenan.orderhub.inventory.domain.model.InventoryMovementType;
import io.github.piresrenan.orderhub.orders.domain.model.OrderStatus;
import io.github.piresrenan.orderhub.organizations.domain.model.OrganizationStatus;
import io.github.piresrenan.orderhub.support.PostgreSqlTestConfiguration;
import io.github.piresrenan.orderhub.tenants.domain.model.TenantStatus;
import io.github.piresrenan.orderhub.users.domain.model.TenantMembershipStatus;
import io.github.piresrenan.orderhub.workforce.domain.model.StaffStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Why: public documentation must describe actual handlers; Covers: generated contract; Prevents: silent drift. */
@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Import(PostgreSqlTestConfiguration.class)
@TestPropertySource(properties = {"orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256"})
class OpenApiContractTest {
    private static final Path COMPATIBILITY = Path.of("docs", "api", "compatibility.md");
    /** The keywords that give a schema its shape; the compatibility page closes them by its rule, without a list. */
    private static final Set<String> SHAPE = Set.of("$ref", "description", "items", "properties", "required", "type");

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;

    @Test
    void generatedContractCoversEveryBusinessHandlerWithUniqueDescribedOperations() throws Exception {
        var document = document();
        var actual = new TreeSet<String>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (handler.getBeanType().getPackageName().startsWith("io.github.piresrenan.orderhub")
                    && handler.getBeanType().getSimpleName().endsWith("Controller")) {
                mapping.getPatternValues().forEach(path -> mapping.getMethodsCondition().getMethods()
                        .forEach(method -> actual.add(method.name().toLowerCase() + " " + path)));
            }
        });
        var documented = new TreeSet<String>();
        var operationIds = new HashSet<String>();
        document.path("paths").properties().forEach(path -> path.getValue().properties().forEach(method -> {
            if (!Set.of("get", "post", "put", "delete", "patch").contains(method.getKey())) return;
            documented.add(method.getKey() + " " + path.getKey());
            var operation = method.getValue();
            assertThat(operation.path("operationId").asString()).isNotBlank();
            assertThat(operationIds.add(operation.path("operationId").asString())).isTrue();
            assertThat(operation.path("summary").asString()).isNotBlank();
            assertThat(operation.path("description").asString()).isNotBlank();
            assertThat(operation.path("tags").isEmpty()).isFalse();
            assertThat(operation.path("responses").has("401")).isTrue();
        }));
        // v1.0.0 contract: the originally qualified 60 operations plus OH-023 Tenant discovery, admitted by the
        // 2026-09-23 v1 scope amendment (ADR-0020, ADR-0021), plus the OH-028 administrative operations (ADR-0024).
        assertThat(actual).hasSize(85);
        assertThat(documented).containsExactlyElementsOf(actual);
        assertThat(document.path("openapi").asString()).startsWith("3.1.");
        assertThat(document.at("/info/version").asString()).isEqualTo("1.0.0");
        assertThat(document.at("/components/securitySchemes/bearerAuth/type").asString()).isEqualTo("http");
        assertThat(document.at("/components/securitySchemes/bearerAuth/scheme").asString()).isEqualTo("bearer");
        assertThat(document.at("/servers/0/url").asString()).isEqualTo("/");
        assertThat(document.toString()).doesNotContain("TrustedActorContext", "AuthenticatedUserPrincipal", "VerifiedExternalIdentity", "\"keyDigest\"", "\"fingerprint\"", "jwk-set-uri");
        Files.createDirectories(Path.of("target", "contracts"));
        Files.writeString(Path.of("target", "contracts", "openapi.json"), json.writerWithDefaultPrettyPrinter().writeValueAsString(document));
    }

    @Test
    void contractPreservesOrdersAndCredentialResponseSemantics() throws Exception {
        var document = document();
        var orders = document.at("/paths/~1orders/post");
        assertThat(orders.path("responses").propertyNames()).contains("201", "400", "401", "403", "409", "413", "422", "500", "503");
        // Today 1 when the identity cannot be resolved for a moment and 5 while no public key of the issuer is held.
        // Both are text, not a closed list, on every operation: the wait may change in 1.x.
        document.path("paths").properties().forEach(path -> path.getValue().properties().forEach(method -> {
            var retryAfter = method.getValue().at("/responses/503/headers/Retry-After");
            assertThat(retryAfter.path("schema").toString()).as("%s %s", method.getKey(), path.getKey())
                    .isEqualTo("{\"type\":\"string\"}");
            assertThat(retryAfter.path("description").asString()).as("%s %s", method.getKey(), path.getKey())
                    .contains("1 after", "5 while", "may change");
        }));
        assertThat(document.at("/components/schemas/ProblemDetail/properties/status").isMissingNode()).isFalse();
        assertThat(document.at("/paths/~1identity~1bootstrap~1staff/post/responses/200/headers/Cache-Control").isMissingNode()).isFalse();
        assertThat(document()).isEqualTo(document);
        // The document is built again for each language of a caller, so each correction must also work on a second one.
        var other = mvc.perform(get("/v3/api-docs").header("Accept-Language", "pt-BR")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(other)).isEqualTo(document);
    }

    @Test
    void nullableVariantDisplayNameTypeOrderIsDeterministic() throws Exception {
        // Why: contract artifacts must be byte-reproducible; Covers: the generated
        // type array; Prevents: JVM hash-seed dependent Set.of iteration order.
        var types = document().at("/components/schemas/CatalogVariantSummary/properties/displayName/type");

        assertThat(types.isArray()).isTrue();
        assertThat(types.size()).isEqualTo(2);
        assertThat(types.get(0).asString()).isEqualTo("string");
        assertThat(types.get(1).asString()).isEqualTo("null");
    }

    @Test
    void idempotencyKeySchemaMatchesRuntimeVisibleAsciiGrammar() throws Exception {
        var parameters =
                document()
                        .at("/paths/~1orders/post/parameters");

        JsonNode schema = null;

        for (var parameter : parameters) {
            if ("Idempotency-Key".equals(
                    parameter.path("name").asString())) {

                schema =
                        parameter.path("schema");

                break;
            }
        }

        if (schema == null) {
            throw new AssertionError(
                    "Idempotency-Key parameter schema must be documented");
        }

        assertThat(schema.path("minLength").asInt())
                .isEqualTo(1);

        assertThat(schema.path("maxLength").asInt())
                .isEqualTo(128);

        assertThat(schema.path("pattern").asString())
                .isNotBlank();

        var pattern =
                java.util.regex.Pattern.compile(
                        schema.path("pattern").asString());

        for (var value : List.of(
                "key",
                "order-key_123",
                "!".repeat(128),
                "~".repeat(128))) {

            assertThat(pattern.matcher(value).matches())
                    .as("accepted Idempotency-Key: %s", value)
                    .isTrue();
        }

        for (var value : List.of(
                "",
                "a".repeat(129),
                "order key",
                "order,key",
                "caf\u00E9",
                "key\n",
                "\tkey",
                "key\u007F")) {

            assertThat(pattern.matcher(value).matches())
                    .as("rejected Idempotency-Key: %s", value)
                    .isFalse();
        }
    }

    @Test
    void exactNumbersAndFlattenedProblemsMatchActualWireRepresentations() throws Exception {
        var schemas = document().path("components").path("schemas");
        for (var name : List.of("CatalogPriceRequest", "CatalogPriceView")) {
            assertThat(schemas.path(name).path("properties").path("minorUnits").path("type").asString()).isEqualTo("integer");
        }
        schemas.properties().forEach(component -> component.getValue().path("properties").properties().forEach(field -> {
            if (Set.of("int32", "int64").contains(field.getValue().path("format").asString())) {
                var type = field.getValue().path("type");
                // A value the server may leave null is exactly "integer or null", still never another number type.
                assertThat(type.isArray() ? type.toString() : type.asString()).as("%s.%s", component.getKey(), field.getKey())
                        .isIn("integer", "[\"integer\",\"null\"]");
            }
        }));
        assertThat(schemas.path("CatalogPriceRequest").path("additionalProperties").asBoolean(true)).isFalse();
        var listParameters = document().at("/paths/~1catalog~1categories/get/parameters");
        for (var parameter : listParameters) {
            if (parameter.path("name").asString().equals("limit")) {
                assertThat(parameter.path("schema").path("default").isIntegralNumber()).isTrue();
                assertThat(parameter.path("schema").path("default").asInt()).isEqualTo(50);
            }
        }
        assertThat(schemas.path("ProblemDetail").path("properties").propertyNames()).contains("code", "errors").doesNotContain("properties");
        assertThat(schemas.path("CatalogVariantCreate").path("properties").path("sku").path("maxLength").asInt()).isEqualTo(64);
        for (var family : List.of("StaffProvisioningIssuance", "ExternalIdentityLinkIssuance", "CustomerLinkIssuance")) {
            var issued = schemas.path(family + "Issued");
            var replay = schemas.path(family + "Replay");
            assertThat(issued.path("required").toString()).contains("credential", "expiresAt");
            assertThat(replay.path("required").size()).isEqualTo(1);
            assertThat(replay.path("additionalProperties").isBoolean()).isTrue();
            assertThat(replay.path("additionalProperties").asBoolean()).isFalse();
            assertThat(issued.path("discriminator").isMissingNode()).isTrue();
        }
    }

    @Test
    void administrativeNamePatternBoundsNormalizedUnicodeWithoutRejectingAcceptedPadding() throws Exception {
        var name = document().at("/components/schemas/AdministrativeNameRequest/properties/name");
        var pattern = java.util.regex.Pattern.compile(name.path("pattern").asString());
        assertThat(name.path("pattern").asString()).isNotBlank();
        var validator = new io.github.piresrenan.orderhub.administration.web.NormalizedAdministrativeName.Validator();
        for (var input : List.of("", " ", "a", "a".repeat(120), "a".repeat(121),
                " " + "😀".repeat(120) + " ", " " + "😀".repeat(121) + " ",
                "\u2000" + "a".repeat(120) + "\u3000", "\u00A0" + "a".repeat(120),
                "\u2007" + "a".repeat(120), "\u202F" + "a".repeat(120))) {
            assertThat(pattern.matcher(input).matches()).as("Normalized code point count %s", input.strip().codePointCount(0, input.strip().length()))
                    .isEqualTo(validator.isValid(input, null));
        }
    }

    @Test
    void catalogNormalizedTextMatchesOwnerValidation() throws Exception {
        var schemas = document().path("components").path("schemas");
        var id = java.util.UUID.fromString("02100000-0000-4000-8000-000000000001");
        var samples = java.util.Arrays.asList(null, "", " ", "a", "\u00A0a\u00A0", "\ta", "a\u0085",
                " " + "😀".repeat(120) + " ", "😀".repeat(121), " " + "😀".repeat(160) + " ", "😀".repeat(161));
        for (var value : samples) {
            for (var name : List.of("CatalogProductCreate", "CatalogProductUpdate")) {
                assertTextParity(schemas.path(name).path("properties").path("brand"), value,
                        () -> io.github.piresrenan.orderhub.catalog.domain.model.Product.create(id, id, "Name", "slug", null, value, List.of()));
                assertTextParity(schemas.path(name).path("properties").path("name"), value, () -> {
                    new io.github.piresrenan.orderhub.catalog.application.port.in.administration.CatalogProductMetadata(value, "slug", null, null);
                    io.github.piresrenan.orderhub.catalog.domain.model.Product.create(id, id, value, "slug", null, List.of());
                });
            }
            for (var name : List.of("CatalogVariantCreate", "CatalogVariantUpdate")) {
                assertTextParity(schemas.path(name).path("properties").path("displayName"), value,
                        () -> io.github.piresrenan.orderhub.catalog.domain.model.ProductVariant.create(id, id, id, "SKU", value, null, null, List.of()));
            }
        }
    }

    private static void assertTextParity(JsonNode schema, String value, Runnable ownerValidation) {
        boolean admitted = true;
        try { ownerValidation.run(); } catch (IllegalArgumentException failure) { admitted = false; }
        boolean described = value == null ? schema.path("type").toString().contains("null")
                : value.codePointCount(0, value.length()) >= schema.path("minLength").asInt(0)
                && value.codePointCount(0, value.length()) <= schema.path("maxLength").asInt(Integer.MAX_VALUE)
                && java.util.regex.Pattern.compile(schema.path("pattern").asString()).matcher(value).matches();
        assertThat(described).as("Catalog owner/string contract parity").isEqualTo(admitted);
    }

    @Test
    void tenantDiscoveryContractDocumentsBoundedScanAndMinimalProjection() throws Exception {
        // Why: clients follow the published contract; ADR-0021 semantics must be explicit there.
        // Covers: GET /tenants parameters, responses, page schema and cache header.
        // Prevents: clients inferring end-of-list from short pages or expecting authority fields.
        var document = document();
        var operation = document.at("/paths/~1tenants/get");
        assertThat(operation.path("operationId").asString()).isEqualTo("tenantsDiscoverSelectable");
        assertThat(operation.path("responses").propertyNames()).contains("200", "400", "401", "500").doesNotContain("404");
        assertThat(operation.at("/responses/200/headers/Cache-Control").isMissingNode()).isFalse();
        assertThat(operation.path("description").asString()).contains("nextAfterId", "not authorization", "no-store");
        var parameters = new java.util.TreeMap<String, JsonNode>();
        operation.path("parameters").forEach(parameter -> parameters.put(parameter.path("name").asString(), parameter));
        assertThat(parameters.keySet()).containsExactly("afterId", "limit");
        assertThat(parameters.get("afterId").at("/schema/format").asString()).isEqualTo("uuid");
        assertThat(parameters.get("limit").at("/schema/minimum").asInt()).isEqualTo(1);
        assertThat(parameters.get("limit").at("/schema/maximum").asInt()).isEqualTo(100);
        assertThat(parameters.get("limit").at("/schema/default").asInt()).isEqualTo(50);
        var page = document.at("/components/schemas/SelectableTenantPage");
        assertThat(page.path("properties").propertyNames()).containsExactlyInAnyOrder("items", "nextAfterId");
        assertThat(page.path("required").toString()).contains("items", "nextAfterId");
        assertThat(page.at("/properties/nextAfterId/type").toString()).contains("null");
        assertThat(document.at("/components/schemas/SelectableTenant/properties").propertyNames()).containsExactlyInAnyOrder("id", "name");
    }

    @Test
    void swaggerUsesLocalContractAndNeverPersistsAuthorization() throws Exception {
        var settings = json.readTree(mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(settings.path("persistAuthorization").asBoolean()).isFalse();
        assertThat(settings.path("validatorUrl").asString()).isEmpty();
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        mvc.perform(get("/orders")).andExpect(status().isUnauthorized());
    }

    @Test
    void moneyAndStockQuantitiesAreBoundedToExactJsonIntegers() throws Exception {
        // Why: JSON clients read integers exactly only up to 2^53 - 1; Covers: every price and stock quantity
        // field, input and output; Prevents: a documented range the service refuses or a client misreads.
        var schemas = document().at("/components/schemas");
        var fields = List.of(
                "CatalogPriceRequest/minorUnits", "CatalogPriceView/minorUnits",
                "InventoryReceiptRequest/quantity", "InventoryAdjustmentRequest/delta",
                "InventorySafetyRequest/expectedSafetyStock", "InventorySafetyRequest/safetyStock",
                "InventoryPositionView/onHand", "InventoryPositionView/committed",
                "InventoryPositionView/backordered", "InventoryPositionView/safetyStock",
                "InventoryMovement/delta");
        for (var field : fields) {
            var parts = field.split("/");
            var property = schemas.path(parts[0]).path("properties").path(parts[1]);
            assertThat(property.isMissingNode()).as(field).isFalse();
            assertThat(property.path("maximum").asLong()).as(field + " maximum").isEqualTo(9_007_199_254_740_991L);
        }
        assertThat(schemas.at("/InventoryAdjustmentRequest/properties/delta/minimum").asLong()).isEqualTo(-9_007_199_254_740_991L);
        assertThat(schemas.at("/InventoryMovement/properties/delta/minimum").asLong()).isEqualTo(-9_007_199_254_740_991L);
    }

    @Test
    void onlyTheseResponseFieldsMayBeNull() throws Exception {
        // Why: a strict client refuses a null that the contract does not declare, and one more null breaks it in 1.x.
        // Covers: every field of every response schema, and the order of the two types.
        // Prevents: a field that starts or stops being null without a decision (#41).
        var nullable = new TreeSet<String>();
        var fields = fields(responseSchemas(document()));
        fields.forEach((name, field) -> {
            var type = field.path("type");
            if (type.valueStream().anyMatch(one -> "null".equals(one.asString()))) {
                nullable.add(name);
                assertThat(type.toString()).as(name).matches("\\[\"(string|integer)\",\"null\"]");
            }
        });
        assertThat(nullable).containsExactly(
                "AdministeredOrganizationPage.nextAfterId",
                "CatalogCategoryView.description", "CatalogCategoryView.parentCategoryId",
                "CatalogProductView.brand", "CatalogProductView.description",
                "CatalogVariantSummary.displayName",
                "CatalogVariantView.displayName", "CatalogVariantView.gtin", "CatalogVariantView.mpn",
                "CreatedOrderItem.unitPriceMinorUnits",
                "CustomerOrderPage.nextBeforeId",
                "CustomerOrderSummary.currencyCode", "CustomerOrderSummary.totalMinorUnits",
                "OpenStaffProvisioning.initialRoleCode", "OpenStaffProvisioning.staffLabel",
                "OpenStaffProvisioningPage.nextAfterId",
                "OrderResponse.currencyCode", "OrderResponse.totalMinorUnits",
                "OrderViewItem.unitPriceMinorUnits",
                "OrderViewResponse.currencyCode", "OrderViewResponse.totalMinorUnits",
                "OrganizationGrantPage.nextAfterUserId",
                "PlatformGrantPage.nextAfterUserId",
                "PlatformTenantPage.nextAfterId",
                "PlatformTenantView.organizationId",
                "ReceivedOrderItem.unitPriceMinorUnits",
                "ReceivedOrderPage.nextBeforeId",
                "ReceivedOrderSummary.currencyCode", "ReceivedOrderSummary.totalMinorUnits",
                "ReceivedOrderView.currencyCode", "ReceivedOrderView.totalMinorUnits",
                "SelectableTenantPage.nextAfterId",
                "StorefrontVariant.variantName",
                "StorefrontVariantPage.nextAfterId",
                "TenantCustomerPage.nextAfterId",
                "TenantStaffMember.authorityBand", "TenantStaffMember.departmentId",
                "TenantStaffMember.departmentName", "TenantStaffMember.membershipStatus",
                "TenantStaffMember.positionId", "TenantStaffMember.positionTitle",
                "TenantStaffMember.staffLabel", "TenantStaffMember.staffSince",
                "TenantStaffPage.nextAfterId",
                "WorkforceDepartmentPage.nextAfterId",
                "WorkforcePositionPage.nextAfterId",
                "WorkforceRolePage.nextAfterCode");
        assertThat(fields.get("StorefrontVariant.variantName").path("description").asString()).contains("null when");
    }

    @Test
    void everyResponseSchemaNamesTheFieldsThatAreAlwaysPresent() throws Exception {
        // Why: a client may rely on a field being there only when the contract says so.
        // Covers: the required list of every response schema, by the exact fields that are left out of one.
        // Prevents: a response schema without the list, and a field that leaves it (#41).
        var optional = new TreeSet<String>();
        responseSchemas(document()).forEach((name, schema) -> {
            var required = schema.path("required").valueStream().map(JsonNode::asString).collect(Collectors.toSet());
            assertThat(required).as(name).isNotEmpty();
            schema.path("properties").propertyNames().stream().filter(field -> !required.contains(field))
                    .forEach(field -> optional.add(name + "." + field));
        });
        assertThat(optional).containsExactly(
                "CatalogCategoryView.description", "CatalogCategoryView.parentCategoryId",
                "CatalogProductView.brand", "CatalogProductView.description",
                "CatalogVariantView.displayName", "CatalogVariantView.gtin", "CatalogVariantView.mpn",
                "ProblemDetail.code", "ProblemDetail.detail", "ProblemDetail.errors", "ProblemDetail.instance");
    }

    @Test
    void responseValuesAreOpenExceptTheTwoClosedLists() throws Exception {
        // Why: with a closed list in a response, each value added in 1.x would be a breaking change, and without any
        // list a client cannot know what to expect.
        // Covers: every field of a response that holds a status, a kind, a type or an authority band, found by its name
        // and compared with its Java enum, and the lists that stay closed.
        // Prevents: a new field of that sort without its values, a list that closes again, and one that opens (#41).
        var document = document();
        var fields = fields(responseSchemas(document));
        var open = new TreeMap<String, List<String>>();
        for (var name : List.of("CustomerOrderSummary", "OrderResponse", "OrderViewResponse", "ReceivedOrderSummary",
                "ReceivedOrderView")) {
            open.put(name + ".status", names(OrderStatus.values()));
        }
        open.put("CatalogProductSummary.status", names(ProductStatus.values()));
        open.put("CatalogProductView.status", names(ProductStatus.values()));
        open.put("CatalogVariantSummary.status", names(ProductVariantStatus.values()));
        open.put("CatalogVariantView.status", names(ProductVariantStatus.values()));
        open.put("AdministrativeTenant.status", names(TenantStatus.values()));
        open.put("OrganizationTenantSummary.status", names(TenantStatus.values()));
        open.put("PlatformTenantView.status", names(TenantStatus.values()));
        open.put("AdministrativeOrganization.status", names(OrganizationStatus.values()));
        open.put("InventoryMovement.type", names(InventoryMovementType.values()));
        open.put("TenantStaffMember.staffStatus", names(StaffStatus.values()));
        open.put("TenantStaffMember.membershipStatus", names(TenantMembershipStatus.values()));
        for (var name : List.of("TenantStaffMember", "WorkforcePosition", "WorkforceRole")) {
            open.put(name + ".authorityBand", names(AuthorityBand.values()));
        }
        // No Java enum holds these two: TenantWorkforceReadService writes them.
        open.put("OpenStaffProvisioning.kind", List.of("INITIAL", "STANDARD"));
        var named = fields.keySet().stream().filter(name -> !name.startsWith("ProblemDetail."))
                .filter(name -> name.matches(".*\\.(status|[a-z]\\w*Status|kind|type|authorityBand)(\\[])?"))
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(named).as("response fields that hold a status, a kind, a type or a band").isEqualTo(open.keySet());
        open.forEach((name, values) -> {
            assertThat(fields.get(name).propertyNames()).as(name).containsExactlyInAnyOrder("type", "description");
            assertThat(fields.get(name).path("type").toString()).as(name)
                    .matches("\"string\"|\\[\"string\",\"null\"]");
            assertThat(fields.get(name).path("description").asString()).as(name).doesNotContain(" or ")
                    .endsWith("Known values: " + String.join(", ", values)
                            + ". A later 1.x release may add one: accept a value you do not know.");
        });
        assertThat(document.at("/paths/~1administration~1tenants~1{tenantId}~1staff-provisioning/get/description")
                .asString()).startsWith("Returns intents").doesNotContain("INITIAL", "STANDARD");

        var closed = new TreeMap<String, String>();
        fields.forEach((name, field) -> {
            if (field.has("enum")) closed.put(name, field.path("enum").toString());
        });
        assertThat(closed).containsExactly(
                entry("InventoryPolicyView.policy", "[\"DENY\",\"ALLOW_BACKORDER\"]"),
                entry("OrderResponse.allocationOutcome",
                        "[\"FULLY_ALLOCATED\",\"PARTIALLY_BACKORDERED\",\"FULLY_BACKORDERED\"]"));
    }

    private static List<String> names(Enum<?>... values) {
        return Stream.of(values).map(Enum::name).toList();
    }

    @Test
    void theBearerChallengeIsOpenAndNoStoreStaysConstant() throws Exception {
        // Why: a constant challenge would make each parameter that RFC 6750 allows after the scheme a breaking change.
        // Covers: WWW-Authenticate on every operation, and Cache-Control where a one-time credential may be returned.
        // Prevents: a challenge that closes again, and a credential response that a cache may keep (#41).
        var document = document();
        var operations = new TreeSet<String>();
        document.path("paths").properties().forEach(path -> path.getValue().properties().forEach(method -> {
            var operation = method.getKey() + " " + path.getKey();
            operations.add(operation);
            var challenge = method.getValue().at("/responses/401/headers/WWW-Authenticate");
            assertThat(challenge.path("schema").toString()).as(operation).isEqualTo("{\"type\":\"string\"}");
            assertThat(challenge.path("description").asString()).as(operation)
                    .contains("The scheme is Bearer", "may add parameters");
        }));
        assertThat(operations).hasSize(85);
        var credential = document.at("/paths/~1identity~1bootstrap~1staff/post/responses/200/headers/Cache-Control");
        assertThat(credential.at("/schema/const").asString()).isEqualTo("no-store");
    }

    @Test
    void aResponsePromisesNothingAboutTheLengthOrThePatternOfItsText() throws Exception {
        // Why: a limit in a response closes the text for all of 1.x, although the client that sends it needs the limit
        // and the one that receives it does not.
        // Covers: every schema that only responses reach, with the schemas and the headers written in the response
        // itself, and the one schema that both sides use, which keeps its limits.
        // Prevents: a limit that comes back with a new annotation on a response (#41).
        var document = document();
        var requested = new TreeMap<String, JsonNode>();
        var limits = new TreeSet<String>();
        document.path("paths").properties().forEach(path -> path.getValue().properties().forEach(method -> {
            collectSchemas(method.getValue().path("requestBody"), document, requested);
            collectTextLimits(method.getKey() + " " + path.getKey(), method.getValue().path("responses"), limits);
        }));
        var answered = responseSchemas(document);
        answered.forEach((name, schema) -> {
            if (!requested.containsKey(name)) collectTextLimits(name, schema, limits);
        });

        assertThat(limits).as("limits of response text").isEmpty();
        assertThat(answered.keySet()).filteredOn(requested::containsKey).containsExactly("ProductVariantAttribute");
        assertThat(answered.get("ProductVariantAttribute").at("/properties/value/maxLength").asInt()).isEqualTo(256);
    }

    @Test
    void theCompatibilityPageNamesEveryConstraintOfAResponse() throws Exception {
        // Why: a constraint that a response writes is closed for all of 1.x, so a client must find each one in the
        // policy, and nobody may add one without seeing that it closes something.
        // Covers: every schema and header of every response, by keyword and by place, against the list of the page in
        // both directions; a keyword that the page gives without a place is closed wherever it is.
        // Prevents: a constraint without its line in the page, and a line that no constraint supports (#41).
        var named = constraintsOfThePage();
        var written = constraintsOfTheResponses(document());
        named.forEach((keyword, places) -> {
            if (places.isEmpty()) written.computeIfPresent(keyword, (same, everywhere) -> places);
        });

        assertThat(written).as("constraints of the responses, against %s", COMPATIBILITY).isEqualTo(named);
    }

    @Test
    void onlySevenResponseObjectsAdmitNoOtherField() throws Exception {
        // Why: a new response field is allowed in 1.x, except in an object that says it has no other.
        // Covers: the six halves of an issued or repeated credential, which a client tells apart by their fields, and
        // the attribute that a request carries too.
        // Prevents: another object that closes without a decision (#41).
        var closed = new TreeSet<String>();
        responseSchemas(document()).forEach((name, schema) -> {
            if (schema.path("additionalProperties").isBoolean()) closed.add(name);
        });

        assertThat(closed).containsExactly(
                "CustomerLinkIssuanceIssued", "CustomerLinkIssuanceReplay",
                "ExternalIdentityLinkIssuanceIssued", "ExternalIdentityLinkIssuanceReplay",
                "ProductVariantAttribute",
                "StaffProvisioningIssuanceIssued", "StaffProvisioningIssuanceReplay");
    }

    @Test
    void anExpectedPolicyOfNullIsInTheTypeAndInTheList() throws Exception {
        // Why: a validator applies the type and the list, so a null in the type alone is refused before it is sent.
        // Covers: the only list of the contract that admits null, and the wanted policy, which does not.
        // Prevents: a client that cannot set the first Inventory policy of a Tenant (#41).
        var request = document().at("/components/schemas/InventoryPolicyRequest/properties");

        assertThat(request.at("/expectedPolicy/type").toString()).isEqualTo("[\"string\",\"null\"]");
        assertThat(request.at("/expectedPolicy/enum").toString()).isEqualTo("[\"DENY\",\"ALLOW_BACKORDER\",null]");
        assertThat(request.at("/policy/type").asString()).isEqualTo("string");
        assertThat(request.at("/policy/enum").toString()).isEqualTo("[\"DENY\",\"ALLOW_BACKORDER\"]");
    }

    @Test
    void everyOperationWithABodyDeclaresTheSizeLimit() throws Exception {
        // Why: one filter limits the body of every operation, so each operation with a body can answer 413.
        // Covers: 413 on those operations and on no other, and both limits in the text of POST /orders.
        // Prevents: a new operation that hides the limit, and an Order client that is told only about the items (#41).
        var document = document();
        var withBody = new TreeSet<String>();
        var declaring = new TreeSet<String>();
        document.path("paths").properties().forEach(path -> path.getValue().forEach(operation -> {
            if (operation.has("requestBody")) withBody.add(operation.path("operationId").asString());
            if (operation.path("responses").has("413")) declaring.add(operation.path("operationId").asString());
        }));
        assertThat(withBody).hasSize(32);
        assertThat(declaring).isEqualTo(withBody);
        assertThat(document.at("/paths/~1orders/post/responses/413/description").asString())
                .contains("number of items", "body");
    }

    @Test
    void workforceSchemasHaveTheirPublicNames() throws Exception {
        // Why: a generated client turns a schema name into a type, so the name of a Java port would become public.
        // Covers: the ten schemas of the workforce reads, named after ADR-0024, and every other schema name.
        // Prevents: an internal class name in the contract (#41).
        assertThat(document().at("/components/schemas").propertyNames())
                .contains("TenantStaffPage", "TenantStaffMember", "OpenStaffProvisioningPage", "OpenStaffProvisioning",
                        "WorkforceDepartmentPage", "WorkforceDepartment", "WorkforcePositionPage", "WorkforcePosition",
                        "WorkforceRolePage", "WorkforceRole")
                .noneMatch(name -> name.contains("UseCase"));
    }

    @Test
    void aProblemTypeAndItsCodeAreDescribedAsIndependent() throws Exception {
        // Why: the type of REQUEST_VALIDATION_FAILED is "validation", so a client that derives one gets it wrong.
        // Covers: the two descriptions. Prevents: a text that suggests the derivation again (#41).
        var problem = document().at("/components/schemas/ProblemDetail/properties");
        for (var field : List.of("type", "code")) {
            assertThat(problem.path(field).path("description").asString()).as(field)
                    .contains("Stable", "cannot be derived from", "docs/api/errors.md").doesNotContain("<code>");
        }
    }

    /** The schemas that a response can carry, by name. */
    private static Map<String, JsonNode> responseSchemas(JsonNode document) {
        var found = new TreeMap<String, JsonNode>();
        document.path("paths").forEach(path -> path.forEach(operation ->
                collectSchemas(operation.path("responses"), document, found)));
        return found;
    }

    private static void collectSchemas(JsonNode node, JsonNode document, Map<String, JsonNode> found) {
        if (node.path("$ref").isString()) {
            var name = node.path("$ref").asString().replace("#/components/schemas/", "");
            if (found.putIfAbsent(name, document.at("/components/schemas/" + name)) == null) {
                collectSchemas(found.get(name), document, found);
            }
        }
        node.forEach(child -> collectSchemas(child, document, found));
    }

    /** The list of the compatibility page: each line gives its keywords, a colon and the places, all as code. */
    private static Map<String, Set<String>> constraintsOfThePage() throws Exception {
        var page = Files.readString(COMPATIBILITY);
        var title = "## What is closed in a response\n";
        assertThat(page).contains(title);
        var section = page.substring(page.indexOf(title) + title.length()).split("\n## ", 2)[0];
        var line = Pattern.compile("((?:`[^`]+`(?:, | and )?)+): (.*)");
        var named = new TreeMap<String, Set<String>>();
        Stream.of(section.split("\n- ")).skip(1).map(text -> text.replaceAll("\\s+", " ").strip()).forEach(text -> {
            var parts = line.matcher(text);
            assertThat(parts.matches()).as("a line of the list: %s", text).isTrue();
            code(parts.group(1)).forEach(keyword -> named.put(keyword, code(parts.group(2))));
        });
        return named;
    }

    /** The words that a text marks as code. */
    private static Set<String> code(String text) {
        return Pattern.compile("`([^`]+)`").matcher(text).results().map(word -> word.group(1))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /** What the schemas and the headers of the responses constrain, by keyword and by place. */
    private static Map<String, Set<String>> constraintsOfTheResponses(JsonNode document) {
        var written = new TreeMap<String, Set<String>>();
        responseSchemas(document).forEach((name, schema) -> collectConstraints(name, schema, written));
        document.path("paths").forEach(path -> path.forEach(operation -> {
            var id = operation.path("operationId").asString();
            operation.path("responses").forEach(response -> {
                response.path("content").forEach(media -> collectConstraints(id, media.path("schema"), written));
                response.path("headers").properties().forEach(header ->
                        collectConstraints(header.getKey(), header.getValue().path("schema"), written));
            });
        }));
        return written;
    }

    private static void collectConstraints(String place, JsonNode schema, Map<String, Set<String>> written) {
        schema.properties().stream().filter(entry -> !SHAPE.contains(entry.getKey())).forEach(entry -> {
            var keyword = entry.getKey();
            var value = entry.getValue();
            // A list of one value is a constant, and a constant is part of what is closed.
            if ("const".equals(keyword) || "enum".equals(keyword) && value.size() == 1) {
                var constant = value.isArray() ? value.get(0) : value;
                written.computeIfAbsent("const", absent -> new TreeSet<>()).add(place + ": " + constant.asString());
            } else {
                written.computeIfAbsent(value.isBoolean() && !value.asBoolean() ? keyword + ": false" : keyword,
                        absent -> new TreeSet<>()).add(place);
            }
        });
        schema.path("properties").properties().forEach(field ->
                collectConstraints(place + "." + field.getKey(), field.getValue(), written));
        if (schema.has("items")) collectConstraints(place + "[]", schema.path("items"), written);
        schema.path("oneOf").forEach(alternative -> collectConstraints(place, alternative, written));
    }

    /** Every place below a node that limits the length or the pattern of a text. */
    private static void collectTextLimits(String path, JsonNode node, Set<String> found) {
        for (var keyword : List.of("minLength", "maxLength", "pattern")) {
            // A field may itself have one of these names; its value is then a schema and not a limit.
            if (node.path(keyword).isValueNode()) found.add(path + " " + keyword);
        }
        node.properties().forEach(child -> collectTextLimits(path + "." + child.getKey(), child.getValue(), found));
        if (node.isArray()) node.forEach(child -> collectTextLimits(path + "[]", child, found));
    }

    /** The fields of the schemas by path: {@code Schema.field}, and {@code Schema.field[]} for the items of a list. */
    private static Map<String, JsonNode> fields(Map<String, JsonNode> schemas) {
        var found = new TreeMap<String, JsonNode>();
        schemas.forEach((name, schema) -> collectFields(name, schema, found));
        return found;
    }

    private static void collectFields(String path, JsonNode schema, Map<String, JsonNode> found) {
        schema.path("properties").properties().forEach(field -> {
            found.put(path + "." + field.getKey(), field.getValue());
            collectFields(path + "." + field.getKey(), field.getValue(), found);
        });
        if (schema.has("items")) {
            found.put(path + "[]", schema.path("items"));
            collectFields(path + "[]", schema.path("items"), found);
        }
    }

    private JsonNode document() throws Exception {
        return json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
}
