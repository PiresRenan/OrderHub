package io.github.piresrenan.orderhub.orders.application.port.in;

import java.util.List;
import java.util.UUID;

public record CreateOrderCommand(
        UUID tenantId,
        UUID customerId,
        List<Item> items,
        CreateOrderIdempotencyKeyDigest idempotencyKeyDigest,
        String currencyCode,
        Long expectedTotalMinorUnits) {

    /** A request without a price. */
    public CreateOrderCommand(
            UUID tenantId,
            UUID customerId,
            List<Item> items,
            CreateOrderIdempotencyKeyDigest idempotencyKeyDigest) {

        this(tenantId, customerId, items, idempotencyKeyDigest, null, null);
    }

    public CreateOrderCommand {

        if ((currencyCode == null) != (expectedTotalMinorUnits == null)) {
            throw new IllegalArgumentException(
                    "Currency and expected total are given together or not at all");
        }

        if (idempotencyKeyDigest == null) {
            throw new IllegalArgumentException(
                    "Create-order idempotency key digest is required");
        }
    }

    public record Item(
            UUID variantId,
            int quantity) {
    }
}