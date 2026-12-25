package io.github.piresrenan.orderhub.orders.application.service;

import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import io.github.piresrenan.orderhub.orders.application.port.in.received.ReadReceivedOrdersUseCase;
import io.github.piresrenan.orderhub.orders.application.port.in.received.ReceivedOrderNotFoundException;
import io.github.piresrenan.orderhub.orders.application.port.in.received.ReceivedOrdersDeniedException;
import io.github.piresrenan.orderhub.orders.application.port.out.OrderListingRepository;
import io.github.piresrenan.orderhub.orders.application.port.out.OrderRepository;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateQuery;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.TenantOperationalState;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveQuery;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.authorization.AuthorizeStaffTenantActionUseCase;

/**
 * Staff reads of the Orders a Tenant received. The Tenant must be ACTIVE, the membership of the actor ACTIVE and
 * ORDERS_VIEW effective, all checked before any Order is read; every refusal is the same outcome.
 */
public final class ReadReceivedOrdersService
        implements ReadReceivedOrdersUseCase {

    private final OrderListingRepository listing;
    private final OrderRepository orders;
    private final IsTenantMembershipOperationallyActiveUseCase memberships;
    private final FindTenantOperationalStateUseCase tenants;
    private final AuthorizeStaffTenantActionUseCase authority;

    public ReadReceivedOrdersService(
            OrderListingRepository listing,
            OrderRepository orders,
            IsTenantMembershipOperationallyActiveUseCase memberships,
            FindTenantOperationalStateUseCase tenants,
            AuthorizeStaffTenantActionUseCase authority) {

        this.listing = Objects.requireNonNull(listing, "listing");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.memberships = Objects.requireNonNull(memberships, "memberships");
        this.tenants = Objects.requireNonNull(tenants, "tenants");
        this.authority = Objects.requireNonNull(authority, "authority");
    }

    @Override
    public Page list(UUID actorUserId, UUID tenantId, UUID beforeId, int limit) {
        require(actorUserId, tenantId);
        var rows = listing.tenantOrders(tenantId, beforeId, limit + 1);
        var page = rows.stream().limit(limit)
                .map(row -> new Summary(row.id(), row.customerId(), row.status().name(), row.createdAt(),
                        row.currencyCode(), row.totalMinorUnits()))
                .toList();
        return new Page(page, rows.size() > limit ? page.getLast().id() : null);
    }

    @Override
    public Order view(UUID actorUserId, UUID tenantId, UUID orderId) {
        require(actorUserId, tenantId);
        var order = orders.findById(tenantId, orderId).orElseThrow(ReceivedOrderNotFoundException::new);
        return new Order(
                new Summary(order.id(), order.customerId(), order.status().name(), order.createdAt(),
                        order.currencyCode(), order.totalMinorUnits()),
                order.items().stream()
                        .map(item -> new Item(item.variantId(), item.quantity(), item.unitPriceMinorUnits()))
                        .toList());
    }

    private void require(UUID actor, UUID tenant) {
        if (!memberships.isOperationallyActive(new IsTenantMembershipOperationallyActiveQuery(actor, tenant))
                || tenants.find(new FindTenantOperationalStateQuery(tenant)).orElse(null)
                        != TenantOperationalState.ACTIVE
                || authority.authorize(actor, tenant, PermissionCode.ORDERS_VIEW) != AuthorizationDecision.ALLOW) {
            throw new ReceivedOrdersDeniedException();
        }
    }
}
