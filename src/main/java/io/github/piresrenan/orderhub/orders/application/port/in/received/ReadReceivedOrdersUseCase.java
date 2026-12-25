package io.github.piresrenan.orderhub.orders.application.port.in.received;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The Orders a Tenant received. Every read checks ORDERS_VIEW first.
 */
public interface ReadReceivedOrdersUseCase {

    /** One Order without its items. */
    record Summary(UUID id, UUID customerId, String status, Instant createdAt, String currencyCode,
            Long totalMinorUnits) {
    }

    /** A page and the cursor of the next one, null at the end. */
    record Page(List<Summary> items, UUID nextBeforeId) {
        public Page {
            items = List.copyOf(items);
        }
    }

    /** One item of an Order. */
    record Item(UUID variantId, int quantity, Long unitPriceMinorUnits) {
    }

    /** One Order with its items. */
    record Order(Summary summary, List<Item> items) {
        public Order {
            items = List.copyOf(items);
        }
    }

    /**
     * Lists the Orders of the Tenant, newest first.
     *
     * @param actorUserId authenticated User
     * @param tenantId Tenant selector
     * @param beforeId exclusive cursor, or null
     * @param limit 1 to 100
     * @return one page
     * @throws ReceivedOrdersDeniedException when the actor may not view the Orders of this Tenant
     */
    Page list(UUID actorUserId, UUID tenantId, UUID beforeId, int limit);

    /**
     * Reads one Order of the Tenant.
     *
     * @param actorUserId authenticated User
     * @param tenantId Tenant selector
     * @param orderId Order selector
     * @return the Order
     * @throws ReceivedOrdersDeniedException when the actor may not view the Orders of this Tenant
     * @throws ReceivedOrderNotFoundException when the Tenant has no such Order
     */
    Order view(UUID actorUserId, UUID tenantId, UUID orderId);
}
