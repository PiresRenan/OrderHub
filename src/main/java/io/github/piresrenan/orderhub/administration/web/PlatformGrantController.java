package io.github.piresrenan.orderhub.administration.web;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformGrantPage;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformGrantsUseCase;
import io.github.piresrenan.orderhub.security.application.model.AuthenticatedUserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

/** Administration of Platform grants (ADR-0031). */
@RestController
public final class PlatformGrantController {

    private static final String PROBLEM = "application/problem+json";
    private static final String NO_STORE = "no-store";
    private static final String PATH = "/platform/administrative-grants/{userId}/permissions/{permissionCode}";

    private final PlatformGrantsUseCase grants;

    /** Adapts authenticated requests to the Platform grant contract. */
    public PlatformGrantController(PlatformGrantsUseCase grants) {
        this.grants = grants;
    }

    /**
     * Lists the holders of Platform grants.
     *
     * @param principal authenticated actor, required to hold PLATFORM_GRANTS_MANAGE
     * @param limit page size
     * @param afterUserId exclusive cursor
     * @return one page, one item per User
     */
    @Operation(
            operationId = "platformListPlatformGrants",
            summary = "List the Platform administrative grants",
            description = "Returns one item per User holding Platform grants, with the permission codes, by User "
                    + "identifier. The actor must hold PLATFORM_GRANTS_MANAGE, evaluated before the read. The read "
                    + "reconciles an unknown outcome of a grant or a revocation.",
            tags = "Platform administration")
    @ApiResponse(responseCode = "200", description = "One page of grant holders.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PlatformGrantPage.class)))
    @GetMapping("/platform/administrative-grants")
    ResponseEntity<PlatformGrantPage> list(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Parameter(description = "Page size.", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = "Exclusive cursor: the nextAfterUserId of the previous page.", schema = @Schema(type = "string", format = "uuid"))
            @RequestParam(required = false) UUID afterUserId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(grants.list(principal.userId(), afterUserId, AdministrativePaging.limit(limit)));
    }

    /**
     * Grants a Platform permission; repeating it changes nothing.
     *
     * @param principal authenticated actor, required to hold PLATFORM_GRANTS_MANAGE and the permission
     * @param userId the User receiving it
     * @param permissionCode the Platform permission
     * @return no content
     */
    @Operation(
            operationId = "platformGrantPlatformPermission",
            summary = "Grant a Platform permission",
            description = "Makes the User hold the Platform permission. The actor must hold PLATFORM_GRANTS_MANAGE "
                    + "and the permission itself, and cannot grant to itself. The User must have an active external "
                    + "identity at an issuer the server trusts. Every client registered for this command must require "
                    + "a recent passkey proof.",
            tags = "Platform administration")
    @ApiResponse(responseCode = "204", description = "The User holds the permission.", content = @Content)
    @ApiResponse(responseCode = "404", description = "Authorized lookup found no administrative target", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @PutMapping(PATH)
    ResponseEntity<Void> grant(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Parameter(description = "User identifier.") @PathVariable UUID userId,
            @Parameter(description = "Platform permission code.") @PathVariable String permissionCode) {
        grants.grant(principal.userId(), userId, permissionCode, UUID.randomUUID());
        return ResponseEntity.noContent().build();
    }

    /**
     * Revokes a Platform permission; repeating it changes nothing.
     *
     * @param principal authenticated actor, required to hold PLATFORM_GRANTS_MANAGE
     * @param userId the User losing it
     * @param permissionCode the Platform permission
     * @return no content
     */
    @Operation(
            operationId = "platformRevokePlatformPermission",
            summary = "Revoke a Platform permission",
            description = "Makes the User not hold the Platform permission. The actor must hold "
                    + "PLATFORM_GRANTS_MANAGE and may revoke from itself. The last holder of a permission who can "
                    + "sign in cannot lose it. Every client registered for this command must require a recent "
                    + "passkey proof.",
            tags = "Platform administration")
    @ApiResponse(responseCode = "204", description = "The User does not hold the permission.", content = @Content)
    @ApiResponse(responseCode = "404", description = "Authorized lookup found no administrative target", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "No other holder of the permission can sign in", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @DeleteMapping(PATH)
    ResponseEntity<Void> revoke(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Parameter(description = "User identifier.") @PathVariable UUID userId,
            @Parameter(description = "Platform permission code.") @PathVariable String permissionCode) {
        grants.revoke(principal.userId(), userId, permissionCode, UUID.randomUUID());
        return ResponseEntity.noContent().build();
    }
}
