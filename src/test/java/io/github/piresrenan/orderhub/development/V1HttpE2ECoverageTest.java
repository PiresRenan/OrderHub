package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.context.WebServerApplicationContext;

import tools.jackson.databind.ObjectMapper;

/**
 * Why: every admitted v1 HTTP operation must keep a real-socket end-to-end proof.
 * Covers: the operation set actually served by the running application against an explicit per-operation
 * coverage manifest whose entries must resolve to existing {@code @Test} methods.
 * Prevents: a future business endpoint shipping without classified E2E coverage, and "covered" wildcards.
 */
class V1HttpE2ECoverageTest {
    private static final String SPE = "SeededPlatformAdministrationE2ETest#";
    private static final String SPD = "SeededPlatformTenantDirectoryE2ETest#";
    private static final String STW = "SeededTenantWorkforceReadsE2ETest#";
    private static final String SOA = "SeededOrganizationAdministrationReadsE2ETest#";
    private static final String SCE = "SeededCatalogE2ETest#";
    private static final String SIO = "SeededInventoryOrderE2ETest#";
    private static final String SIL = "SeededIdentityLifecycleE2ETest#";
    private static final String SXE = "SeededExternalIdentityE2ETest#";
    private static final String SPG = "SeededPlatformGrantsE2ETest#";

    /** One primary proving test per operation; shared boundaries are documented in the local HTTP matrix. */
    static final Map<String, String> COVERAGE = coverage();

    private static Map<String, String> coverage() {
        var map = new LinkedHashMap<String, String>();
        map.put("platformListOrganizations", SPE + "platformRoutesRequirePlatformAuthorityAndPlatformHasNoTenantBusinessAccess");
        map.put("platformCreateOrganization", SPE + "organizationSuspensionIsIdempotentAndVisible");
        map.put("platformSuspendOrganization", SPE + "organizationSuspensionIsIdempotentAndVisible");
        map.put("platformRecoverOrganization", SPE + "organizationSuspensionIsIdempotentAndVisible");
        map.put("platformSuspendTenant", SPE + "tenantSuspensionClosesAndRecoveryReopensOnlyThatTenant");
        map.put("platformRecoverTenant", SPE + "tenantSuspensionClosesAndRecoveryReopensOnlyThatTenant");
        map.put("platformCreateTenant", SPE + "placementsAttachMoveAndDetachWithConflicts");
        map.put("platformAttachTenant", SPE + "placementsAttachMoveAndDetachWithConflicts");
        map.put("platformMoveTenant", SPE + "placementsAttachMoveAndDetachWithConflicts");
        map.put("platformDetachTenant", SPE + "placementsAttachMoveAndDetachWithConflicts");
        map.put("organizationListTenants", SPE + "organizationGrantsControlAntiEnumeratingTenantListing");
        map.put("platformGrantOrganizationPermission", SPE + "organizationGrantsControlAntiEnumeratingTenantListing");
        map.put("platformRevokeOrganizationPermission", SPE + "organizationGrantsControlAntiEnumeratingTenantListing");
        map.put("catalogProducts", SCE + "readsAreTenantIsolatedDespiteIdenticalBusinessIdentifiers");
        map.put("catalogProduct", SCE + "readsAreTenantIsolatedDespiteIdenticalBusinessIdentifiers");
        map.put("catalogCategories", SCE + "readsAreTenantIsolatedDespiteIdenticalBusinessIdentifiers");
        map.put("catalogVariants", SCE + "readsAreTenantIsolatedDespiteIdenticalBusinessIdentifiers");
        map.put("catalogVariant", SCE + "readsAreTenantIsolatedDespiteIdenticalBusinessIdentifiers");
        map.put("catalogCategory", SCE + "categoryHierarchyRejectsDuplicatesStaleRevisionsAndCycles");
        map.put("catalogCreateCategory", SCE + "categoryHierarchyRejectsDuplicatesStaleRevisionsAndCycles");
        map.put("catalogUpdateCategory", SCE + "categoryHierarchyRejectsDuplicatesStaleRevisionsAndCycles");
        map.put("catalogReparentCategory", SCE + "categoryHierarchyRejectsDuplicatesStaleRevisionsAndCycles");
        map.put("catalogCreateProduct", SCE + "productAndVariantStateMachinesEnforceTransitionsAndTerminalArchive");
        map.put("catalogUpdateProduct", SCE + "productAndVariantStateMachinesEnforceTransitionsAndTerminalArchive");
        map.put("catalogAssignCategories", SCE + "productAndVariantStateMachinesEnforceTransitionsAndTerminalArchive");
        map.put("catalogActivateProduct", SCE + "productAndVariantStateMachinesEnforceTransitionsAndTerminalArchive");
        map.put("catalogArchiveProduct", SCE + "productAndVariantStateMachinesEnforceTransitionsAndTerminalArchive");
        map.put("catalogCreateVariant", SCE + "productAndVariantStateMachinesEnforceTransitionsAndTerminalArchive");
        map.put("catalogUpdateVariant", SCE + "productAndVariantStateMachinesEnforceTransitionsAndTerminalArchive");
        map.put("catalogActivateVariant", SCE + "productAndVariantStateMachinesEnforceTransitionsAndTerminalArchive");
        map.put("catalogDeactivateVariant", SCE + "productAndVariantStateMachinesEnforceTransitionsAndTerminalArchive");
        map.put("catalogArchiveVariant", SCE + "productAndVariantStateMachinesEnforceTransitionsAndTerminalArchive");
        map.put("catalogPrice", SCE + "pricesAreRevisionedAndRequirePriceAuthority");
        map.put("catalogSetPrice", SCE + "pricesAreRevisionedAndRequirePriceAuthority");
        map.put("inventoryListPositions", SIO + "inventoryReadsReflectTheSeedAndAreTenantIsolated");
        map.put("inventoryGetPosition", SIO + "inventoryReadsReflectTheSeedAndAreTenantIsolated");
        map.put("inventoryListMovements", SIO + "inventoryReadsReflectTheSeedAndAreTenantIsolated");
        map.put("inventoryGetPolicy", SIO + "inventoryReadsReflectTheSeedAndAreTenantIsolated");
        map.put("inventoryRecordReceipt", SIO + "movementsAreIdempotentValidatedAndConfinedToTheirTenant");
        map.put("inventoryRecordAdjustment", SIO + "movementsAreIdempotentValidatedAndConfinedToTheirTenant");
        map.put("inventorySetPolicy", SIO + "policyAndSafetyStockUseOptimisticExpectations");
        map.put("inventorySetSafetyStock", SIO + "policyAndSafetyStockUseOptimisticExpectations");
        map.put("ordersCreate", SIO + "ordersAllocateByTenantPolicyAndReplayIdempotently");
        var lists = "SeededOrderListsE2ETest#";
        map.put("ordersList", lists + "anAbsentAndAForeignCustomerAreTheSameRefusalAndAnInvalidPageIsRejected");
        map.put("ordersListReceived", lists + "theCompanyReadsWhatItReceivedAndEveryRefusalIsTheSame");
        map.put("ordersViewReceived", lists + "theCompanyReadsWhatItReceivedAndEveryRefusalIsTheSame");
        map.put("ordersView", SIO + "ordersAreVisibleOnlyToTheirCustomerInTheirTenant");
        map.put("identityIssueStaffProvisioning", SIL + "normalStaffProvisioningUsesThePublishedPlacementAndHonoursCancellation");
        map.put("identityCancelStaffProvisioning", SIL + "normalStaffProvisioningUsesThePublishedPlacementAndHonoursCancellation");
        map.put("identitySuspendMembership", SIL + "membershipLifecycleIsIdempotentScopedAndTerminal");
        map.put("identityRecoverMembership", SIL + "membershipLifecycleIsIdempotentScopedAndTerminal");
        map.put("identityTerminateMembership", SIL + "membershipLifecycleIsIdempotentScopedAndTerminal");
        map.put("identityIssueCustomerAccountProof", SIL + "customerAccountLinkProofsAreReplayableCancellableAndTenantBound");
        map.put("identityCancelCustomerAccountProof", SIL + "customerAccountLinkProofsAreReplayableCancellableAndTenantBound");
        map.put("identityConsumeCustomerAccountProof", SIL + "customerAccountLinkProofsAreReplayableCancellableAndTenantBound");
        map.put("identityIssueInitialStaffProvisioning", SIL + "initialStaffCeremonyEstablishesTheFirstStaffOfTheEmptyTenantOnce");
        map.put("identityCancelInitialStaffProvisioning", SIL + "initialStaffCeremonyEstablishesTheFirstStaffOfTheEmptyTenantOnce");
        map.put("identityBootstrapStaff", SIL + "initialStaffCeremonyEstablishesTheFirstStaffOfTheEmptyTenantOnce");
        map.put("identityListExternalAccounts", SXE + "externalIdentityLinkLifecycleKeepsOneInternalUser");
        map.put("identityIssueExternalLinkProof", SXE + "externalIdentityLinkLifecycleKeepsOneInternalUser");
        map.put("identityCancelExternalLinkProof", SXE + "externalIdentityLinkLifecycleKeepsOneInternalUser");
        map.put("identityBootstrapExternalLink", SXE + "externalIdentityLinkLifecycleKeepsOneInternalUser");
        map.put("identityUnlinkExternalAccount", SXE + "externalIdentityLinkLifecycleKeepsOneInternalUser");
        // OH-028 (ADR-0024): Platform Tenant reads and retry-safe creation.
        map.put("platformListTenants", SPD + "listingPagesThroughEveryTenantByIdentifier");
        map.put("platformGetTenant", SPD + "readReconcilesAnUnknownOutcomeAndCarriesThePlacement");
        map.put("platformEstablishTenant", SPD + "establishingIsRetrySafeAndNeverUpdates");
        map.put("identityAdministrativeCapabilities", SOA + "capabilitiesDescribeOnlyTheCaller");
        map.put("platformGetOrganization", SOA + "readingOneOrganizationNeedsViewAuthorityBeforeTheLookup");
        map.put("platformEstablishOrganization", SOA + "establishingAnOrganizationIsRetrySafe");
        map.put("platformListOrganizationGrants", SOA + "grantsAreListedByUserAndPaged");
        map.put("organizationDiscoverAdministered", SOA + "discoverySkipsOrganizationsThatAreNotActiveWhileTheCursorAdvances");
        map.put("identityListTenantStaff", STW + "staffDirectoryShowsMembershipPlacementAndRolesByStaffIdentifier");
        map.put("identityListOpenStaffProvisioning", STW + "openInvitationsDropExpiredAndCancelledIntentsWithoutLeakingCredentials");
        map.put("identityListWorkforceDepartments", STW + "catalogsListDepartmentsPositionsAndAssignableRoles");
        map.put("identityListWorkforcePositions", STW + "catalogsListDepartmentsPositionsAndAssignableRoles");
        map.put("identityListWorkforceRoles", STW + "catalogsListDepartmentsPositionsAndAssignableRoles");
        // OH-030 (ADR-0031): Platform grant administration.
        map.put("platformListPlatformGrants", SPG + "holdersAreListedByUserAndPaged");
        map.put("platformGrantPlatformPermission", SPG + "grantAndRevokeStateTheWantedStateAndAlwaysLeaveEvidence");
        map.put("platformRevokePlatformPermission", SPG + "grantAndRevokeStateTheWantedStateAndAlwaysLeaveEvidence");
        // OH-046 (ADR-0032): the Customers of a Tenant.
        var customers = "SeededCustomerDirectoryE2ETest#";
        map.put("identityEstablishCustomer", customers + "aCustomerIsCreatedOnceUnderItsReferenceAndReadWhereLocationSays");
        map.put("identityViewCustomer", customers + "aCustomerIsCreatedOnceUnderItsReferenceAndReadWhereLocationSays");
        map.put("identityListCustomers", customers + "aPageFollowsTheCustomerIdentifierAndTheReferenceFindsOne");
        var storefront = "SeededStorefrontE2ETest#";
        map.put("storefrontCustomerAccounts", storefront + "theCallerSeesOnlyItsOwnAccountsInTheTenant");
        map.put("storefrontVariants", storefront + "onlyActiveVariantsOfActiveProductsWithAPriceInTheCurrencyAreOffered");
        // OH-023 (ADR-0021): self-scoped Tenant discovery, admitted to v1.0.0 by scope amendment.
        map.put("tenantsDiscoverSelectable", "SeededTenantDiscoveryE2ETest#everyPersonaDiscoversExactlyItsSelectableTenants");
        return java.util.Collections.unmodifiableMap(map);
    }

    @Test
    void everyServedBusinessOperationHasAnExistingRealSocketE2ETest() throws Exception {
        var servedPaths = new LinkedHashMap<String, String>();
        try (var context = LocalDevelopmentApplication.start(0, 0)) {
            var app = "http://127.0.0.1:" + ((WebServerApplicationContext) context).getWebServer().getPort();
            var response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(app + "/v3/api-docs")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            var served = new TreeSet<String>();
            var paths = new ObjectMapper().readTree(response.body()).get("paths");
            for (var path : paths.propertyNames()) {
                // Health and documentation are operational endpoints, never part of the business contract.
                assertThat(path).doesNotStartWith("/actuator").doesNotStartWith("/livez").doesNotStartWith("/readyz")
                        .doesNotStartWith("/v3").doesNotStartWith("/swagger");
                for (var method : paths.get(path).propertyNames()) {
                    served.add(paths.get(path).get(method).get("operationId").asString());
                    servedPaths.put(paths.get(path).get(method).get("operationId").asString(), path);
                }
            }
            assertThat(served).containsExactlyInAnyOrderElementsOf(COVERAGE.keySet());
        }
        for (var entry : COVERAGE.entrySet()) {
            assertThat(entry.getValue()).as(entry.getKey()).matches("^Seeded[A-Za-z]+E2ETest#[a-z][A-Za-z]+$");
            var parts = entry.getValue().split("#");
            var type = Class.forName(V1HttpE2ECoverageTest.class.getPackageName() + "." + parts[0]);
            var method = type.getDeclaredMethod(parts[1]);
            assertThat(method.isAnnotationPresent(Test.class)).as(entry.getValue()).isTrue();
            var source = Files.readString(Path.of("src", "test", "java", type.getName().replace('.', '/') + ".java"),
                    StandardCharsets.UTF_8);
            var body = methodBody(source, parts[1]);
            for (var fragment : pathFragments(servedPaths.get(entry.getKey()))) {
                assertThat(body).as("%s must cite the path %s in %s", entry.getKey(), servedPaths.get(entry.getKey()),
                        entry.getValue()).contains(fragment);
            }
        }
    }

    /** The literal parts of a path template, without the variables and the trailing slash. */
    static java.util.List<String> pathFragments(String template) {
        var fragments = new java.util.ArrayList<String>();
        for (var part : template.split("\\{[^}]*\\}")) {
            var trimmed = part.replaceAll("/+$", "");
            if (!trimmed.isEmpty()) {
                fragments.add(trimmed);
            }
        }
        return fragments;
    }

    /** The text of one method, found by name and delimited by its braces; strings and comments do not count. */
    static String methodBody(String source, String name) {
        var start = source.indexOf("void " + name + "(");
        assertThat(start).as("method %s in the test source", name).isGreaterThanOrEqualTo(0);
        var open = source.indexOf('{', start);
        var depth = 0;
        for (var i = open; i < source.length(); i++) {
            var c = source.charAt(i);
            if (source.startsWith("\"\"\"", i)) {
                i = source.indexOf("\"\"\"", i + 3) + 2;
            } else if (c == '"' || c == '\'') {
                i++;
                while (source.charAt(i) != c) {
                    i += source.charAt(i) == '\\' ? 2 : 1;
                }
            } else if (source.startsWith("//", i)) {
                i = source.indexOf('\n', i);
            } else if (source.startsWith("/*", i)) {
                i = source.indexOf("*/", i + 2) + 1;
            } else if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return source.substring(open, i + 1);
            }
        }
        throw new AssertionError("Unbalanced method " + name);
    }

    @Test
    void theCoverageRuleReadsPathsAndMethodsExactly() {
        // Why: the rule that a test must cite its operation path is only as good as the helpers that implement it.
        // Covers: path templates with variables, and a method body with braces inside strings and comments.
        // Prevents: a method that cites nothing passing because the scanner stopped at a brace in a string.
        assertThat(pathFragments("/catalog/variants/{id}/prices/{currency}")).containsExactly("/catalog/variants", "/prices");
        assertThat(pathFragments("/orders")).containsExactly("/orders");
        var source = "class T { void a() { var s = \"}{\"; // }\n /* } */ call(\"/x\"); } void b() { other(); } }";
        assertThat(methodBody(source, "a")).contains("/x").doesNotContain("other");
    }
}
