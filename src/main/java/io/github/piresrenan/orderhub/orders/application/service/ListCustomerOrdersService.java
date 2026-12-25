package io.github.piresrenan.orderhub.orders.application.service;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import io.github.piresrenan.orderhub.authorization.application.port.in.AuthorizeCustomerOwnedResourceActionUseCase;
import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationPersona;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import io.github.piresrenan.orderhub.authorization.domain.model.TenantAuthorizationRequest;
import io.github.piresrenan.orderhub.authorization.domain.model.TenantAuthorizationScope;
import io.github.piresrenan.orderhub.authorization.domain.relationship.AuthorizationRelationship;
import io.github.piresrenan.orderhub.authorization.domain.relationship.RelationshipAuthorizationContext;
import io.github.piresrenan.orderhub.customers.application.port.in.CustomerAccountBindingResolution;
import io.github.piresrenan.orderhub.customers.application.port.in.ResolveCustomerAccountBindingUseCase;
import io.github.piresrenan.orderhub.orders.application.port.in.CustomerOrderAccessDeniedException;
import io.github.piresrenan.orderhub.orders.application.port.in.ListCustomerOrdersUseCase;
import io.github.piresrenan.orderhub.orders.application.port.out.OrderListingRepository;

/**
 * Proves the exact Customer account binding before listing that Customer's Orders.
 */
public final class ListCustomerOrdersService
        implements ListCustomerOrdersUseCase {

    private final OrderListingRepository orders;
    private final ResolveCustomerAccountBindingUseCase bindings;
    private final AuthorizeCustomerOwnedResourceActionUseCase authorization;

    public ListCustomerOrdersService(
            OrderListingRepository orders,
            ResolveCustomerAccountBindingUseCase bindings,
            AuthorizeCustomerOwnedResourceActionUseCase authorization) {

        this.orders = Objects.requireNonNull(orders, "orders");
        this.bindings = Objects.requireNonNull(bindings, "bindings");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
    }

    @Override
    public Page list(UUID actorUserId, UUID tenantId, UUID customerId, UUID beforeId, int limit) {
        var scope = new TenantAuthorizationScope(tenantId);
        Set<AuthorizationRelationship> relationships =
                bindings.resolve(tenantId, customerId, actorUserId) == CustomerAccountBindingResolution.BOUND
                        ? Set.of(AuthorizationRelationship.RESOURCE_OWNER)
                        : Set.of();
        var decision = authorization.authorize(
                new TenantAuthorizationRequest(actorUserId, AuthorizationPersona.CUSTOMER, scope,
                        PermissionCode.CUSTOMER_ORDERS_VIEW),
                new RelationshipAuthorizationContext(actorUserId, AuthorizationPersona.CUSTOMER, scope,
                        relationships));
        if (decision != AuthorizationDecision.ALLOW) {
            throw new CustomerOrderAccessDeniedException();
        }
        var rows = orders.customerOrders(tenantId, customerId, beforeId, limit + 1);
        var page = rows.stream().limit(limit)
                .map(row -> new Summary(row.id(), row.status(), row.createdAt(), row.currencyCode(),
                        row.totalMinorUnits()))
                .toList();
        return new Page(page, rows.size() > limit ? page.getLast().id() : null);
    }
}
