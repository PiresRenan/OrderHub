package io.github.piresrenan.orderhub.orders.adapter.in.web;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import io.github.piresrenan.orderhub.orders.domain.model.Order;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.ArraySchema;

public record CreateOrderRequest(

        @NotNull(message = "customerId is required")
        @Schema(
                description = "Customer identifier that must resolve to an account bound to the authenticated actor.",
                format = "uuid",
                requiredMode = Schema.RequiredMode.REQUIRED)
        UUID customerId,

        @NotEmpty(message = "items must contain at least one item")
        @ArraySchema(minItems = 1, arraySchema = @Schema(description = "Requested items; nonnull elements and the configured technical maximum are enforced", requiredMode = Schema.RequiredMode.REQUIRED), schema = @Schema(implementation = Item.class))
        List<@NotNull(message = "items must not contain null elements") @Valid Item> items,

        @Pattern(regexp = "^[A-Z]{3}$", message = "currencyCode must be an ISO 4217 code")
        @Schema(
                description = "Currency of the total shown to the Customer. Given together with "
                        + "expectedTotalMinorUnits, or both omitted for an Order without a price.",
                types = {"string", "null"}, pattern = "^[A-Z]{3}$",
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        String currencyCode,

        @DecimalMin(value = "0", message = "expectedTotalMinorUnits must not be negative")
        @Max(value = Order.MAX_EXACT_JSON_INTEGER, message = "expectedTotalMinorUnits is too large")
        @Digits(integer = 16, fraction = 0, message = "expectedTotalMinorUnits must be an integer")
        @Schema(
                description = "Total shown to the Customer, in minor units. The Order is refused when the "
                        + "current prices give another total.",
                type = "integer", types = {"integer", "null"}, format = "int64", minimum = "0",
                maximum = "9007199254740991", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        BigDecimal expectedTotalMinorUnits) {

    /** Both price fields are present or both are absent. */
    @AssertTrue(message = "currencyCode and expectedTotalMinorUnits are given together or not at all")
    @Schema(hidden = true)
    public boolean isPriceExpectationPaired() {
        return (currencyCode == null) == (expectedTotalMinorUnits == null);
    }

    @Schema(name = "CreateOrderItem")
    public record Item(

            @NotNull(message = "variantId is required")
            @Schema(
                    description = "Catalog Variant identifier being ordered.",
                    format = "uuid",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            UUID variantId,

            @NotNull(message = "quantity is required")
            @Positive(message = "quantity must be greater than zero")
            @Schema(
                    description = "Requested quantity for this Variant. Must be greater than zero.",
                    type = "integer", types = {"integer"}, format = "int32", minimum = "1", maximum = "2147483647",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            Integer quantity) {
    }
}