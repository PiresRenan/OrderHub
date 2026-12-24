package io.github.piresrenan.orderhub.administration.web;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeOrganization;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeOrganizationReadUseCase;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.OrganizationGrantPage;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformTenantPage;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformTenantView;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformTenantViewUseCase;
import io.github.piresrenan.orderhub.security.application.model.AuthenticatedUserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;

/**
 * Platform administrative reads and retry-safe creation (ADR-0024). Every success is {@code no-store}, and the
 * Platform permission is evaluated before any lookup of the target.
 */
@RestController
public final class PlatformAdministrationReadController {

    private static final String PROBLEM = "application/problem+json";
    private static final String NO_STORE = "no-store";

    private final PlatformTenantViewUseCase tenants;
    private final AdministrativeOrganizationReadUseCase organizations;

    /** Adapts authenticated requests to the Platform read contracts. */
    public PlatformAdministrationReadController(PlatformTenantViewUseCase tenants,
            AdministrativeOrganizationReadUseCase organizations) {
        this.tenants = tenants;
        this.organizations = organizations;
    }

    /**
     * Lists Tenants by identifier.
     *
     * @param principal authenticated actor, required to hold PLATFORM_TENANTS_MANAGE
     * @param limit page size
     * @param afterId exclusive cursor
     * @return one page
     */
    @Operation(
            operationId = "platformListTenants",
            summary = "List Tenants",
            description = "Returns Tenants in identifier order, each with its Organization placement. The actor must "
                    + "hold PLATFORM_TENANTS_MANAGE, evaluated before the read. Pages are current-state reads, "
                    + "not snapshots, and carry no total. nextAfterId is null only at the end.",
            tags = "Platform administration")
    @ApiResponse(responseCode = "200", description = "One page of Tenants.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PlatformTenantPage.class)))
    @GetMapping("/platform/tenants")
    ResponseEntity<PlatformTenantPage> listTenants(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Parameter(description = "Page size.", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = "Exclusive cursor: the nextAfterId of the previous page.", schema = @Schema(type = "string", format = "uuid"))
            @RequestParam(required = false) UUID afterId) {
        return privateResponse(tenants.list(principal.userId(), afterId, AdministrativePaging.limit(limit)));
    }

    /**
     * Reads one Tenant.
     *
     * @param principal authenticated actor, required to hold PLATFORM_TENANTS_MANAGE
     * @param tenantId Tenant identifier
     * @return the Tenant with its placement
     */
    @Operation(
            operationId = "platformGetTenant",
            summary = "Get a Tenant",
            description = "Returns the Tenant and its Organization placement. The actor must hold "
                    + "PLATFORM_TENANTS_MANAGE, evaluated before the lookup. The read has no side effect and "
                    + "reconciles an unknown outcome of the creation.",
            tags = "Platform administration")
    @ApiResponse(responseCode = "200", description = "The Tenant.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PlatformTenantView.class)))
    @ApiResponse(responseCode = "404", description = "Authorized lookup found no administrative target", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @GetMapping("/platform/tenants/{tenantId}")
    ResponseEntity<PlatformTenantView> getTenant(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Parameter(description = "Tenant identifier.") @PathVariable UUID tenantId) {
        return privateResponse(tenants.get(principal.userId(), tenantId));
    }

    /**
     * Establishes a Tenant under a client-chosen identifier, safely repeatable.
     *
     * @param principal authenticated actor, required to hold PLATFORM_TENANTS_MANAGE
     * @param tenantId client-chosen version 4 or 7 UUID, one per creation intention
     * @param request Tenant name
     * @return 201 when created, 200 when it already exists with the same name
     */
    @Operation(
            operationId = "platformEstablishTenant",
            summary = "Establish a Tenant",
            description = "Creates an ACTIVE, unattached Tenant under the identifier the client chose, or returns the "
                    + "existing Tenant when it has the same normalized name. A Tenant that exists under that "
                    + "identifier with another name is a conflict. The operation never changes an existing Tenant. "
                    + "The actor must hold PLATFORM_TENANTS_MANAGE, evaluated before any lookup. The identifier "
                    + "must be a canonical RFC 9562 UUID of version 4 or 7.",
            tags = "Platform administration")
    @ApiResponse(responseCode = "201", description = "Tenant created.",
            headers = {
                @Header(name = "Location", description = "URI of the created Tenant.", schema = @Schema(type = "string", format = "uri-reference")),
                @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string"))},
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PlatformTenantView.class)))
    @ApiResponse(responseCode = "200", description = "The Tenant already existed with the same name; nothing changed.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PlatformTenantView.class)))
    @ApiResponse(responseCode = "409", description = "A Tenant exists under this identifier with another name", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @PutMapping("/platform/tenants/{tenantId}")
    ResponseEntity<PlatformTenantView> establishTenant(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Parameter(description = "Client-chosen Tenant identifier: canonical UUID, version 4 or 7.", schema = @Schema(type = "string", format = "uuid"))
            @PathVariable String tenantId,
            @Valid @RequestBody AdministrationController.NameRequest request) {
        var id = ClientChosenIdentifier.parse(tenantId);
        var established = tenants.establish(principal.userId(), id, request.name(), UUID.randomUUID());
        var response = established.created()
                ? ResponseEntity.created(URI.create("/platform/tenants/" + id))
                : ResponseEntity.ok();
        return response.cacheControl(CacheControl.noStore()).body(established.tenant());
    }

    /**
     * Reads one Organization.
     *
     * @param principal authenticated actor, required to hold PLATFORM_ORGANIZATIONS_VIEW
     * @param organizationId Organization identifier
     * @return the Organization
     */
    @Operation(
            operationId = "platformGetOrganization",
            summary = "Get an Organization",
            description = "Returns the Organization. The actor must hold PLATFORM_ORGANIZATIONS_VIEW, evaluated before "
                    + "the lookup. The read has no side effect and reconciles an unknown outcome of the creation.",
            tags = "Platform administration")
    @ApiResponse(responseCode = "200", description = "The Organization.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = AdministrativeOrganization.class)))
    @ApiResponse(responseCode = "404", description = "Authorized lookup found no administrative target", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @GetMapping("/platform/organizations/{organizationId}")
    ResponseEntity<AdministrativeOrganization> getOrganization(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Parameter(description = "Organization identifier.") @PathVariable UUID organizationId) {
        return privateResponse(organizations.get(principal.userId(), organizationId));
    }

    /**
     * Establishes an Organization under a client-chosen identifier, safely repeatable.
     *
     * @param principal authenticated actor, required to hold PLATFORM_ORGANIZATIONS_MANAGE
     * @param organizationId client-chosen version 4 or 7 UUID, one per creation intention
     * @param request Organization name
     * @return 201 when created, 200 when it already exists with the same name
     */
    @Operation(
            operationId = "platformEstablishOrganization",
            summary = "Establish an Organization",
            description = "Creates an ACTIVE Organization under the identifier the client chose, or returns the "
                    + "existing Organization when it has the same normalized name. An Organization that exists under "
                    + "that identifier with another name is a conflict. The operation never changes an existing "
                    + "Organization. The actor must hold PLATFORM_ORGANIZATIONS_MANAGE, evaluated before any lookup. "
                    + "The identifier must be a canonical RFC 9562 UUID of version 4 or 7.",
            tags = "Platform administration")
    @ApiResponse(responseCode = "201", description = "Organization created.",
            headers = {
                @Header(name = "Location", description = "URI of the created Organization.", schema = @Schema(type = "string", format = "uri-reference")),
                @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string"))},
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = AdministrativeOrganization.class)))
    @ApiResponse(responseCode = "200", description = "The Organization already existed with the same name; nothing changed.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = AdministrativeOrganization.class)))
    @ApiResponse(responseCode = "409", description = "An Organization exists under this identifier with another name", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @PutMapping("/platform/organizations/{organizationId}")
    ResponseEntity<AdministrativeOrganization> establishOrganization(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Parameter(description = "Client-chosen Organization identifier: canonical UUID, version 4 or 7.", schema = @Schema(type = "string", format = "uuid"))
            @PathVariable String organizationId,
            @Valid @RequestBody AdministrationController.NameRequest request) {
        var id = ClientChosenIdentifier.parse(organizationId);
        var established = organizations.establish(principal.userId(), id, request.name(), UUID.randomUUID());
        var response = established.created()
                ? ResponseEntity.created(URI.create("/platform/organizations/" + id))
                : ResponseEntity.ok();
        return response.cacheControl(CacheControl.noStore()).body(established.organization());
    }

    /**
     * Lists the holders of administrative grants in an Organization.
     *
     * @param principal authenticated actor, required to hold PLATFORM_ORGANIZATION_GRANTS_MANAGE
     * @param organizationId Organization identifier
     * @param limit page size
     * @param afterUserId exclusive cursor
     * @return one page, one item per User
     */
    @Operation(
            operationId = "platformListOrganizationGrants",
            summary = "List the administrative grants of an Organization",
            description = "Returns one item per User holding grants in the Organization, with the permission codes, by "
                    + "User identifier. The actor must hold PLATFORM_ORGANIZATION_GRANTS_MANAGE, evaluated before the "
                    + "lookup. The read reconciles an unknown outcome of a grant or a revocation.",
            tags = "Platform administration")
    @ApiResponse(responseCode = "200", description = "One page of grant holders.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = OrganizationGrantPage.class)))
    @ApiResponse(responseCode = "404", description = "Authorized lookup found no administrative target", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @GetMapping("/platform/organizations/{organizationId}/administrative-grants")
    ResponseEntity<OrganizationGrantPage> listOrganizationGrants(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Parameter(description = "Organization identifier.") @PathVariable UUID organizationId,
            @Parameter(description = "Page size.", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = "Exclusive cursor: the nextAfterUserId of the previous page.", schema = @Schema(type = "string", format = "uuid"))
            @RequestParam(required = false) UUID afterUserId) {
        return privateResponse(organizations.grants(principal.userId(), organizationId, afterUserId, AdministrativePaging.limit(limit)));
    }

    private static <T> ResponseEntity<T> privateResponse(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
