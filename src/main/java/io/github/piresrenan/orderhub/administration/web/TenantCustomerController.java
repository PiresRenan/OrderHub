package io.github.piresrenan.orderhub.administration.web;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.piresrenan.orderhub.customers.application.port.in.directory.CustomerDirectoryUseCase;
import io.github.piresrenan.orderhub.security.application.model.AuthenticatedUserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

/**
 * The Customers of a Tenant (ADR-0032). The authority is checked before any Customer is touched; every refusal is
 * the 403 of the other operations of this path, and only a permission holder learns that a Customer is absent. Every
 * success is {@code no-store}.
 */
@RestController
public final class TenantCustomerController {

    private static final String NO_STORE = "no-store";
    private static final String PROBLEM = "application/problem+json";
    private static final String TAG = "Customers";
    private static final String TENANT_DESCRIPTION = "Tenant UUID selector; owner application policy establishes authority independently of this path";
    private static final String REFERENCE_DESCRIPTION = "The Tenant's own code for the Customer, unique in the Tenant: "
            + "a letter or digit, then up to 63 letters, digits, dots, underscores or hyphens. It is a code and must "
            + "not contain the name, contact or document number of the Customer.";

    private final CustomerDirectoryUseCase customers;

    public TenantCustomerController(CustomerDirectoryUseCase customers) {
        this.customers = customers;
    }

    /** Body of an establishment. */
    @Schema(name = "CustomerReferenceRequest")
    record ReferenceRequest(
            @Schema(description = REFERENCE_DESCRIPTION, pattern = "^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$", requiredMode = Schema.RequiredMode.REQUIRED)
            String reference) {
    }

    /** One Customer. */
    @Schema(name = "TenantCustomer")
    record View(
            @Schema(description = "Customer identifier.", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID customerId,
            @Schema(description = REFERENCE_DESCRIPTION, requiredMode = Schema.RequiredMode.REQUIRED)
            String reference,
            @Schema(description = "When the Customer was created.", type = "string", format = "date-time", requiredMode = Schema.RequiredMode.REQUIRED)
            Instant createdAt,
            @Schema(description = "Whether a User account is linked to the Customer.", requiredMode = Schema.RequiredMode.REQUIRED)
            boolean accountLinked) {
    }

    /** One page of Customers. */
    @Schema(name = "TenantCustomerPage")
    record Page(
            @Schema(description = "Customers, by identifier.", requiredMode = Schema.RequiredMode.REQUIRED)
            List<View> items,
            @Schema(description = "Cursor of the next page; null at the end.", types = {"string", "null"}, format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID nextAfterId) {
    }

    @Operation(
            operationId = "identityEstablishCustomer",
            summary = "Establish a Customer",
            description = "Creates the Customer under the identifier the client chose, or returns the existing Customer "
                    + "when it has the same reference; it never changes an existing Customer. Requires an ACTIVE Tenant, "
                    + "an ACTIVE membership of the actor and current CUSTOMERS_MANAGE, evaluated before any lookup; any "
                    + "failure of that is the uniform identity-lifecycle-unavailable 403. The identifier must be a "
                    + "canonical RFC 9562 UUID of version 4 or 7. " + REFERENCE_DESCRIPTION,
            tags = TAG)
    @ApiResponse(responseCode = "201", description = "Customer created.",
            headers = {
                @Header(name = "Location", description = "URI of the created Customer.", schema = @Schema(type = "string", format = "uri-reference")),
                @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string"))},
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = View.class)))
    @ApiResponse(responseCode = "200", description = "The Customer already existed with the same reference; nothing changed.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = View.class)))
    @ApiResponse(responseCode = "409", description = "The Customer exists with another reference, or another Customer has this reference.", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @PutMapping(value = "/administration/tenants/{tenantId}/customers/{customerId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<View> establish(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal actor,
            @Parameter(description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID tenantId,
            @Parameter(description = "Client-chosen Customer identifier: canonical UUID, version 4 or 7.", schema = @Schema(type = "string", format = "uuid")) @PathVariable String customerId,
            @RequestBody ReferenceRequest request) {
        var id = ClientChosenIdentifier.parse(customerId);
        var established = customers.establish(actor.userId(), tenantId, id, request.reference(), UUID.randomUUID());
        var response = established.created()
                ? ResponseEntity.created(URI.create("/administration/tenants/" + tenantId + "/customers/" + id))
                : ResponseEntity.ok();
        return response.cacheControl(CacheControl.noStore()).body(view(established.customer()));
    }

    @Operation(
            operationId = "identityViewCustomer",
            summary = "View one Customer",
            description = "Returns one Customer of the Tenant. Requires an ACTIVE Tenant, an ACTIVE membership of the "
                    + "actor and current CUSTOMERS_VIEW; any failure is the uniform identity-lifecycle-unavailable 403, "
                    + "and only a permission holder receives 404 for a Customer the Tenant does not have.",
            tags = TAG)
    @ApiResponse(responseCode = "200", description = "The Customer.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = View.class)))
    @ApiResponse(responseCode = "404", description = "The Tenant has no such Customer.", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @GetMapping("/administration/tenants/{tenantId}/customers/{customerId}")
    ResponseEntity<View> one(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal actor,
            @Parameter(description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID tenantId,
            @Parameter(description = "Requested Customer identifier.", schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID customerId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(view(customers.view(actor.userId(), tenantId, customerId)));
    }

    @Operation(
            operationId = "identityListCustomers",
            summary = "List the Customers of a Tenant",
            description = "Returns the Customers of the Tenant by identifier. With reference, returns the one Customer "
                    + "that has exactly that reference, or none; afterId cannot be combined with it. Requires an ACTIVE "
                    + "Tenant, an ACTIVE membership of the actor and current CUSTOMERS_VIEW; any failure is the uniform "
                    + "identity-lifecycle-unavailable 403.",
            tags = TAG)
    @ApiResponse(responseCode = "200", description = "One page of Customers.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = Page.class)))
    @GetMapping("/administration/tenants/{tenantId}/customers")
    ResponseEntity<Page> list(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal actor,
            @Parameter(description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID tenantId,
            @Parameter(description = "Page size.", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = "Exclusive cursor: the nextAfterId of the previous page.", schema = @Schema(type = "string", format = "uuid"))
            @RequestParam(required = false) UUID afterId,
            @Parameter(description = "Exact reference to find.", schema = @Schema(type = "string"))
            @RequestParam(required = false) String reference) {
        var page = customers.list(actor.userId(), tenantId, afterId, reference, AdministrativePaging.limit(limit));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Page(page.items().stream().map(TenantCustomerController::view).toList(), page.nextAfterId()));
    }

    private static View view(CustomerDirectoryUseCase.Customer customer) {
        return new View(customer.customerId(), customer.reference(), customer.createdAt(), customer.accountLinked());
    }
}
