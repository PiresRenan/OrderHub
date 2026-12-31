package io.github.piresrenan.orderhub.administration.web;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.piresrenan.orderhub.security.application.model.AuthenticatedUserPrincipal;
import io.github.piresrenan.orderhub.workforce.application.port.in.ReadTenantWorkforceUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

/**
 * Tenant workforce reads for the administration console (ADR-0024 operations 4 to 8). The Tenant must be ACTIVE, the
 * actor's membership ACTIVE and the named Staff permission effective; every failure, including an absent Tenant, is
 * the same 403 identity-lifecycle-unavailable. Every success is {@code no-store}.
 */
@RestController
public final class TenantWorkforceReadController {

    private static final String NO_STORE = "no-store";
    private static final String LIMIT_DESCRIPTION = "Page size.";
    private static final String CURSOR_DESCRIPTION = "Exclusive cursor: the nextAfterId of the previous page.";
    private static final String TENANT_DESCRIPTION = "Tenant UUID selector; owner application policy establishes authority independently of this path";

    private final ReadTenantWorkforceUseCase workforce;

    /** Adapts authenticated requests to the Tenant workforce read contract. */
    public TenantWorkforceReadController(ReadTenantWorkforceUseCase workforce) {
        this.workforce = workforce;
    }

    /**
     * Lists the Staff of a Tenant.
     *
     * @param actor authenticated actor, required to hold TENANT_MEMBERS_VIEW in the Tenant
     * @param tenantId Tenant selector
     * @param limit page size
     * @param afterId exclusive cursor
     * @return one page of Staff
     */
    @Operation(
            operationId = "identityListTenantStaff",
            summary = "List the Staff of a Tenant",
            description = "Returns every Staff member of the Tenant whatever its status, by Staff identifier, with the "
                    + "internal User identifier the membership commands address, membership status, placement, role codes "
                    + "and staffSince (null when no one knows the date). Requires an ACTIVE Tenant, an ACTIVE membership of "
                    + "the actor and current TENANT_MEMBERS_VIEW; any failure is the uniform identity-lifecycle-unavailable "
                    + "403. Platform authority never reads a Tenant's Staff directory.",
            tags = "Identity and Tenant lifecycle")
    @ApiResponse(responseCode = "200", description = "One page of Staff.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReadTenantWorkforceUseCase.StaffPage.class)))
    @GetMapping("/administration/tenants/{tenantId}/staff")
    ResponseEntity<ReadTenantWorkforceUseCase.StaffPage> staff(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal actor,
            @Parameter(description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID tenantId,
            @Parameter(description = LIMIT_DESCRIPTION, schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = CURSOR_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @RequestParam(required = false) UUID afterId) {
        return privateResponse(workforce.staff(actor.userId(), tenantId, afterId, AdministrativePaging.limit(limit)));
    }

    /**
     * Lists the open Staff provisioning intents of a Tenant.
     *
     * @param actor authenticated actor, required to hold TENANT_MEMBERS_MANAGE in the Tenant
     * @param tenantId Tenant selector
     * @param limit page size
     * @param afterId exclusive cursor
     * @return one page of open intents
     */
    @Operation(
            operationId = "identityListOpenStaffProvisioning",
            summary = "List the open Staff provisioning intents of a Tenant",
            description = "Returns intents that are not consumed, not cancelled and not expired by the database time of "
                    + "the read, by intent identifier, with kind INITIAL or STANDARD. Expired intents are filtered after "
                    + "the scan and still advance the cursor, so a page can be short or empty while nextAfterId is not "
                    + "null; the end is signalled only by a null cursor. No credential, digest, fingerprint or "
                    + "correlation is returned. Requires an ACTIVE Tenant, an ACTIVE membership of the actor and current "
                    + "TENANT_MEMBERS_MANAGE; any failure is the uniform identity-lifecycle-unavailable 403.",
            tags = "Identity and Tenant lifecycle")
    @ApiResponse(responseCode = "200", description = "One page of open intents.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReadTenantWorkforceUseCase.OpenProvisioningPage.class)))
    @GetMapping("/administration/tenants/{tenantId}/staff-provisioning")
    ResponseEntity<ReadTenantWorkforceUseCase.OpenProvisioningPage> openProvisioning(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal actor,
            @Parameter(description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID tenantId,
            @Parameter(description = LIMIT_DESCRIPTION, schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = CURSOR_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @RequestParam(required = false) UUID afterId) {
        return privateResponse(workforce.openProvisioning(actor.userId(), tenantId, afterId, AdministrativePaging.limit(limit)));
    }

    /**
     * Lists the departments of a Tenant.
     *
     * @param actor authenticated actor, required to hold TENANT_MEMBERS_MANAGE in the Tenant
     * @param tenantId Tenant selector
     * @param limit page size
     * @param afterId exclusive cursor
     * @return one page of departments
     */
    @Operation(
            operationId = "identityListWorkforceDepartments",
            summary = "List the departments of a Tenant",
            description = "Returns the departments a Staff provisioning request may name, by identifier. Requires an "
                    + "ACTIVE Tenant, an ACTIVE membership of the actor and current TENANT_MEMBERS_MANAGE; any failure "
                    + "is the uniform identity-lifecycle-unavailable 403.",
            tags = "Identity and Tenant lifecycle")
    @ApiResponse(responseCode = "200", description = "One page of departments.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReadTenantWorkforceUseCase.DepartmentPage.class)))
    @GetMapping("/administration/tenants/{tenantId}/workforce/departments")
    ResponseEntity<ReadTenantWorkforceUseCase.DepartmentPage> departments(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal actor,
            @Parameter(description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID tenantId,
            @Parameter(description = LIMIT_DESCRIPTION, schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = CURSOR_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @RequestParam(required = false) UUID afterId) {
        return privateResponse(workforce.departments(actor.userId(), tenantId, afterId, AdministrativePaging.limit(limit)));
    }

    /**
     * Lists the job positions of a Tenant.
     *
     * @param actor authenticated actor, required to hold TENANT_MEMBERS_MANAGE in the Tenant
     * @param tenantId Tenant selector
     * @param limit page size
     * @param afterId exclusive cursor
     * @return one page of positions
     */
    @Operation(
            operationId = "identityListWorkforcePositions",
            summary = "List the job positions of a Tenant",
            description = "Returns the job positions a Staff provisioning request may name, by identifier. Requires an "
                    + "ACTIVE Tenant, an ACTIVE membership of the actor and current TENANT_MEMBERS_MANAGE; any failure "
                    + "is the uniform identity-lifecycle-unavailable 403.",
            tags = "Identity and Tenant lifecycle")
    @ApiResponse(responseCode = "200", description = "One page of positions.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReadTenantWorkforceUseCase.PositionPage.class)))
    @GetMapping("/administration/tenants/{tenantId}/workforce/positions")
    ResponseEntity<ReadTenantWorkforceUseCase.PositionPage> positions(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal actor,
            @Parameter(description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID tenantId,
            @Parameter(description = LIMIT_DESCRIPTION, schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = CURSOR_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @RequestParam(required = false) UUID afterId) {
        return privateResponse(workforce.positions(actor.userId(), tenantId, afterId, AdministrativePaging.limit(limit)));
    }

    /**
     * Lists the roles a provisioning request may name.
     *
     * @param actor authenticated actor, required to hold TENANT_MEMBERS_MANAGE in the Tenant
     * @param tenantId Tenant selector
     * @param limit page size
     * @param afterCode exclusive cursor
     * @return one page of roles
     */
    @Operation(
            operationId = "identityListWorkforceRoles",
            summary = "List the roles a provisioning request may name",
            description = "Returns the Tenant's own roles and the system roles that are not SYSTEM_LOCKED, merged and "
                    + "ordered by code. privileged follows the delegation policy: TENANT_PROTECTED or the "
                    + "TENANT_GOVERNANCE band. A listed role is not a promise that the actor may assign it; the "
                    + "provisioning command keeps enforcing delegation. Requires an ACTIVE Tenant, an ACTIVE membership "
                    + "of the actor and current TENANT_MEMBERS_MANAGE; any failure is the uniform "
                    + "identity-lifecycle-unavailable 403.",
            tags = "Identity and Tenant lifecycle")
    @ApiResponse(responseCode = "200", description = "One page of roles.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReadTenantWorkforceUseCase.RolePage.class)))
    @GetMapping("/administration/tenants/{tenantId}/workforce/roles")
    ResponseEntity<ReadTenantWorkforceUseCase.RolePage> roles(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal actor,
            @Parameter(description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID tenantId,
            @Parameter(description = LIMIT_DESCRIPTION, schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = "Exclusive cursor: the nextAfterCode of the previous page.", schema = @Schema(type = "string", pattern = AdministrativePaging.CODE_PATTERN))
            @RequestParam(required = false) String afterCode) {
        return privateResponse(workforce.roles(actor.userId(), tenantId, AdministrativePaging.afterCode(afterCode),
                AdministrativePaging.limit(limit)));
    }

    private static <T> ResponseEntity<T> privateResponse(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
