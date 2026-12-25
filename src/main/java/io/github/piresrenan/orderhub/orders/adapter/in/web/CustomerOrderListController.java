package io.github.piresrenan.orderhub.orders.adapter.in.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.piresrenan.orderhub.orders.application.port.in.ListCustomerOrdersUseCase;
import io.github.piresrenan.orderhub.orders.domain.model.OrderStatus;
import io.github.piresrenan.orderhub.security.application.model.TrustedActorContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

/** The list of a Customer's own Orders (ADR-0032). Every success is {@code no-store}. */
@RestController
@Tag(name = "Orders", description = "Customer self-service Order creation and read operations.")
public final class CustomerOrderListController {

    private final ListCustomerOrdersUseCase orders;

    public CustomerOrderListController(ListCustomerOrdersUseCase orders) {
        this.orders = orders;
    }

    /** One Order without its items. */
    @Schema(name = "CustomerOrderSummary")
    record Summary(
            @Schema(description = "Order identifier.", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID id,
            @Schema(description = "Order lifecycle status.", requiredMode = Schema.RequiredMode.REQUIRED)
            OrderStatus status,
            @Schema(description = "When the Order was created.", type = "string", format = "date-time", requiredMode = Schema.RequiredMode.REQUIRED)
            Instant createdAt,
            @Schema(description = "Currency of the frozen price; null for an Order without a price.", types = {"string", "null"}, requiredMode = Schema.RequiredMode.REQUIRED)
            String currencyCode,
            @Schema(description = "Frozen total in minor units; null for an Order without a price.", type = "integer", types = {"integer", "null"}, format = "int64", requiredMode = Schema.RequiredMode.REQUIRED)
            Long totalMinorUnits) {
    }

    /** One page of Orders. */
    @Schema(name = "CustomerOrderPage")
    record Page(
            @Schema(description = "Orders, newest first.", requiredMode = Schema.RequiredMode.REQUIRED)
            List<Summary> items,
            @Schema(description = "Cursor of the next page; null at the end.", types = {"string", "null"}, format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
            UUID nextBeforeId) {
    }

    @Operation(
            operationId = "ordersList",
            summary = "List a Customer's own orders",
            description = "Returns the Orders of one Customer, newest first. The actor must hold "
                    + "CUSTOMER_ORDERS_VIEW and be bound to the Customer; an absent Customer and a Customer of "
                    + "someone else are the same 403. A beforeId that is not an Order of this Customer gives an "
                    + "empty page with no cursor.",
            parameters = @Parameter(
                    name = "X-Tenant-Id",
                    in = ParameterIn.HEADER,
                    required = true,
                    description = "Active Tenant selector, validated against the authenticated internal identity, "
                            + "active membership and Tenant state.",
                    schema = @Schema(type = "string", format = "uuid")))
    @ApiResponse(responseCode = "200", description = "One page of Orders.",
            headers = @Header(name = "Cache-Control", description = "no-store", schema = @Schema(type = "string")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = Page.class)))
    @ApiResponse(responseCode = "400", description = "The page size or a selector is invalid.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "The Customer is not one the actor may read.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = org.springframework.http.ProblemDetail.class)))
    @GetMapping(value = "/orders", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Page> list(
            @Parameter(hidden = true) TrustedActorContext actorContext,
            @Parameter(description = "Customer bound to the authenticated actor.", schema = @Schema(type = "string", format = "uuid"))
            @RequestParam UUID customerId,
            @Parameter(description = "Page size.", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "50"))
            @RequestParam(defaultValue = "50") int limit,
            @Parameter(description = "Exclusive cursor: the nextBeforeId of the previous page.", schema = @Schema(type = "string", format = "uuid"))
            @RequestParam(required = false) UUID beforeId) {
        if (limit < 1 || limit > ListCustomerOrdersUseCase.MAXIMUM_LIMIT) {
            throw new OrderPageLimitInvalidException();
        }
        var page = orders.list(actorContext.userId(), actorContext.tenantId(), customerId, beforeId, limit);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new Page(page.items().stream()
                        .map(item -> new Summary(item.id(), item.status(), item.createdAt(), item.currencyCode(),
                                item.totalMinorUnits()))
                        .toList(), page.nextBeforeId()));
    }
}
