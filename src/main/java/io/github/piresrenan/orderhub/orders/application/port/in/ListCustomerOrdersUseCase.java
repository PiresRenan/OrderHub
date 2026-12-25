package io.github.piresrenan.orderhub.orders.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.github.piresrenan.orderhub.orders.domain.model.OrderStatus;

/**
 * A Customer's own Orders, newest first.
 */
public interface ListCustomerOrdersUseCase {

    /** Largest page. */
    int MAXIMUM_LIMIT = 100;

    /** One Order without its items. */
    record Summary(UUID id, OrderStatus status, Instant createdAt, String currencyCode, Long totalMinorUnits) {
    }

    /** A page and the cursor of the next one, null at the end. */
    record Page(List<Summary> items, UUID nextBeforeId) {
        public Page {
            items = List.copyOf(items);
        }
    }

    /**
     * Lists the Orders of a Customer the actor is bound to.
     *
     * @param actorUserId authenticated User
     * @param tenantId trusted Tenant
     * @param customerId Customer selector
     * @param beforeId exclusive cursor, or null
     * @param limit 1 to 100
     * @return one page
     * @throws CustomerOrderAccessDeniedException for an absent or foreign Customer
     */
    Page list(UUID actorUserId, UUID tenantId, UUID customerId, UUID beforeId, int limit);
}
