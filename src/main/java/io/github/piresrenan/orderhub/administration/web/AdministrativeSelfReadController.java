package io.github.piresrenan.orderhub.administration.web;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministeredOrganizationPage;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeCapabilities;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeOrganizationReadUseCase;
import io.github.piresrenan.orderhub.security.application.model.AuthenticatedUserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

/**
 * Self-scoped administrative reads (ADR-0024 operations 9 and 13): the caller sees only its own capabilities and
 * the Organizations it administers. There is no target, so there is no per-target error and no permission check.
 */
@RestController
public final class AdministrativeSelfReadController {

    private static final String NO_STORE = "no-store";

    private final AdministrativeOrganizationReadUseCase organizations;

    /** Adapts authenticated requests to the self-scoped read contract. */
    public AdministrativeSelfReadController(AdministrativeOrganizationReadUseCase organizations) {
        this.organizations = organizations;
    }

    /**
     * Reads the caller's own administrative capabilities.
     *
     * @param principal authenticated actor
     * @return the capabilities, for presentation only
     */
    @Operation(
            operationId = "identityAdministrativeCapabilities",
            summary = "Read the caller's administrative capabilities",
            description = "Returns the caller's own internal User identifier, the Platform permission codes the caller "
                    + "holds and whether the caller holds a grant in any Organization. It is presentation data, "
                    + "never authority, and must not be cached as authority.",
            tags = "Identity and Tenant lifecycle")
    @ApiResponse(responseCode = "200", description = "The caller's capabilities.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = AdministrativeCapabilities.class)))
    @GetMapping("/identity/administrative-capabilities")
    ResponseEntity<AdministrativeCapabilities> capabilities(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal) {
        return privateResponse(organizations.capabilities(principal.userId()));
    }

    /**
     * Discovers the Organizations the caller administers.
     *
     * @param principal authenticated actor
     * @param limit page size
     * @param afterId exclusive cursor
     * @return one page, possibly short or empty while the cursor is not null
     */
    @Operation(
            operationId = "organizationDiscoverAdministered",
            summary = "Discover the Organizations the caller administers",
            description = "Returns the ACTIVE Organizations in which the caller holds an Organization-scope grant, by "
                    + "identifier. Organizations that are not ACTIVE are filtered after the scan and still advance "
                    + "the cursor, so a page can be short or empty while nextAfterId is not null: a client must "
                    + "not infer the end from a short page. nextAfterId is null only at the end.",
            tags = "Organization administration")
    @ApiResponse(responseCode = "200", description = "One page of administered Organizations.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = AdministeredOrganizationPage.class)))
    @GetMapping("/organizations")
    ResponseEntity<AdministeredOrganizationPage> administered(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Parameter(description = "Page size.", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = "Exclusive cursor: the nextAfterId of the previous page.", schema = @Schema(type = "string", format = "uuid"))
            @RequestParam(required = false) UUID afterId) {
        return privateResponse(organizations.administered(principal.userId(), afterId, AdministrativePaging.limit(limit)));
    }

    private static <T> ResponseEntity<T> privateResponse(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
