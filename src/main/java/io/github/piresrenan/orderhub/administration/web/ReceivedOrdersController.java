package io.github.piresrenan.orderhub.administration.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.piresrenan.orderhub.orders.application.port.in.received.ReadReceivedOrdersUseCase;
import io.github.piresrenan.orderhub.security.application.model.AuthenticatedUserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

/**
 * The Orders a Tenant received (ADR-0032). ORDERS_VIEW is checked before any read; every refusal is the 403 of the
 * other reads of this path, and only a permission holder learns that an Order is absent. Every success is
 * {@code no-store}.
 */
@RestController
public final class ReceivedOrdersController {

    private static final String NO_STORE = "no-store";
    private static final String TAG = "Received orders";
    private static final String TENANT_DESCRIPTION = "Tenant UUID selector; owner application policy establishes authority independently of this path";

    private final ReadReceivedOrdersUseCase orders;

    public ReceivedOrdersController(ReadReceivedOrdersUseCase orders) {
        this.orders = orders;
    }

    /** One Order without its items. */
    @Schema(name = "ReceivedOrderSummary")
    record Summary(
            @Schema(description = "Order identifier.", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID id,
            @Schema(description = "Customer that placed the Order.", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID customerId,
            @Schema(description = "Order lifecycle status.", allowableValues = "CREATED", requiredMode = Schema.RequiredMode.REQUIRED)
            String status,
            @Schema(description = "When the Order was created.", type = "string", format = "date-time", requiredMode = Schema.RequiredMode.REQUIRED)
            Instant createdAt,
            @Schema(description = "Currency of the frozen price; null for an Order without a price.", types = {"string", "null"}, requiredMode = Schema.RequiredMode.REQUIRED)
            String currencyCode,
            @Schema(description = "Frozen total in minor units; null for an Order without a price.", type = "integer", types = {"integer", "null"}, format = "int64", requiredMode = Schema.RequiredMode.REQUIRED)
            Long totalMinorUnits) {
    }

    /** One page of Orders. */
    @Schema(name = "ReceivedOrderPage")
    record Page(
            @Schema(description = "Orders, newest first.", requiredMode = Schema.RequiredMode.REQUIRED)
            List<Summary> items,
            @Schema(description = "Cursor of the next page; null at the end.", types = {"string", "null"}, format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID nextBeforeId) {
    }

    /** One item of an Order. */
    @Schema(name = "ReceivedOrderItem")
    record Item(
            @Schema(description = "Catalog Variant identifier.", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID variantId,
            @Schema(description = "Ordered quantity.", type = "integer", types = {"integer"}, format = "int32", requiredMode = Schema.RequiredMode.REQUIRED)
            int quantity,
            @Schema(description = "Frozen unit price in minor units; null for an Order without a price.", type = "integer", types = {"integer", "null"}, format = "int64", requiredMode = Schema.RequiredMode.REQUIRED)
            Long unitPriceMinorUnits) {
    }

    /** One Order with its items. */
    @Schema(name = "ReceivedOrderView")
    record View(
            @Schema(description = "Order identifier.", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID id,
            @Schema(description = "Customer that placed the Order.", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID customerId,
            @Schema(description = "Order lifecycle status.", allowableValues = "CREATED", requiredMode = Schema.RequiredMode.REQUIRED)
            String status,
            @Schema(description = "When the Order was created.", type = "string", format = "date-time", requiredMode = Schema.RequiredMode.REQUIRED)
            Instant createdAt,
            @Schema(description = "Currency of the frozen price; null for an Order without a price.", types = {"string", "null"}, requiredMode = Schema.RequiredMode.REQUIRED)
            String currencyCode,
            @Schema(description = "Frozen total in minor units; null for an Order without a price.", type = "integer", types = {"integer", "null"}, format = "int64", requiredMode = Schema.RequiredMode.REQUIRED)
            Long totalMinorUnits,
            @Schema(description = "Order items.", requiredMode = Schema.RequiredMode.REQUIRED)
            List<Item> items) {
    }

    @Operation(
            operationId = "ordersListReceived",
            summary = "List the Orders a Tenant received",
            description = "Returns the Orders of the Tenant, newest first. Requires an ACTIVE Tenant, an ACTIVE "
                    + "membership of the actor and current ORDERS_VIEW; any failure is the uniform "
                    + "identity-lifecycle-unavailable 403. A beforeId that is not an Order of this Tenant gives an "
                    + "empty page with no cursor.",
            tags = TAG)
    @ApiResponse(responseCode = "200", description = "One page of Orders.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = Page.class)))
    @GetMapping("/administration/tenants/{tenantId}/orders")
    ResponseEntity<Page> list(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal actor,
            @Parameter(description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID tenantId,
            @Parameter(description = "Page size.", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = AdministrativePaging.DEFAULT_LIMIT) int limit,
            @Parameter(description = "Exclusive cursor: the nextBeforeId of the previous page.", schema = @Schema(type = "string", format = "uuid"))
            @RequestParam(required = false) UUID beforeId) {
        var page = orders.list(actor.userId(), tenantId, beforeId, AdministrativePaging.limit(limit));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new Page(page.items().stream()
                        .map(item -> new Summary(item.id(), item.customerId(), item.status(), item.createdAt(),
                                item.currencyCode(), item.totalMinorUnits()))
                        .toList(), page.nextBeforeId()));
    }

    @Operation(
            operationId = "ordersViewReceived",
            summary = "View one Order a Tenant received",
            description = "Returns one Order of the Tenant with its items. Requires the same authority as the list; "
                    + "any refusal is the uniform identity-lifecycle-unavailable 403, and only a permission holder "
                    + "receives 404 for an Order the Tenant does not have.",
            tags = TAG)
    @ApiResponse(responseCode = "200", description = "The Order.",
            headers = @Header(name = "Cache-Control", description = NO_STORE, schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = View.class)))
    @ApiResponse(responseCode = "404", description = "The Tenant has no such Order.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @GetMapping("/administration/tenants/{tenantId}/orders/{orderId}")
    ResponseEntity<View> view(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUserPrincipal actor,
            @Parameter(description = TENANT_DESCRIPTION, schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID tenantId,
            @Parameter(description = "Requested Order identifier.", schema = @Schema(type = "string", format = "uuid")) @PathVariable UUID orderId) {
        var order = orders.view(actor.userId(), tenantId, orderId);
        var summary = order.summary();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new View(summary.id(), summary.customerId(), summary.status(), summary.createdAt(),
                        summary.currencyCode(), summary.totalMinorUnits(), order.items().stream()
                                .map(item -> new Item(item.variantId(), item.quantity(), item.unitPriceMinorUnits()))
                                .toList()));
    }
}
