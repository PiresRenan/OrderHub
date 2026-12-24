package io.github.piresrenan.orderhub.orders.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.github.piresrenan.orderhub.orders.domain.model.OrderStatus;

/**
 * Order headers, newest first and by identifier when dates are equal. A cursor that is not an Order of the
 * listed scope gives no rows.
 */
public interface OrderListingRepository {

    /** One Order header. */
    record Row(UUID id, UUID customerId, OrderStatus status, Instant createdAt, String currencyCode,
            Long totalMinorUnits) {
    }

    /**
     * Orders of one Customer.
     *
     * @param tenantId Tenant
     * @param customerId Customer
     * @param beforeId exclusive cursor, or null for the newest
     * @param limit most rows returned
     * @return rows
     */
    List<Row> customerOrders(UUID tenantId, UUID customerId, UUID beforeId, int limit);

    /**
     * Every Order of one Tenant.
     *
     * @param tenantId Tenant
     * @param beforeId exclusive cursor, or null for the newest
     * @param limit most rows returned
     * @return rows
     */
    List<Row> tenantOrders(UUID tenantId, UUID beforeId, int limit);
}
