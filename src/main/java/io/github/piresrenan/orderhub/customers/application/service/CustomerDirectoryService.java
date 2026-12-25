package io.github.piresrenan.orderhub.customers.application.service;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import io.github.piresrenan.orderhub.customers.application.port.in.directory.CustomerDirectoryDeniedException;
import io.github.piresrenan.orderhub.customers.application.port.in.directory.CustomerDirectoryUseCase;
import io.github.piresrenan.orderhub.customers.application.port.in.directory.CustomerNotFoundException;
import io.github.piresrenan.orderhub.customers.application.port.in.directory.CustomerReferenceInUseException;
import io.github.piresrenan.orderhub.customers.application.port.in.directory.CustomerStateConflictException;
import io.github.piresrenan.orderhub.customers.application.port.out.CustomerDirectoryRepository;
import io.github.piresrenan.orderhub.customers.application.port.out.CustomerLinkTransactionExecutor;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateQuery;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.TenantOperationalState;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveQuery;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.authorization.AuthorizeStaffTenantActionUseCase;

/** Creates and reads Customers for the Staff of their Tenant. */
public final class CustomerDirectoryService implements CustomerDirectoryUseCase {
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    private final CustomerDirectoryRepository customers;
    private final CustomerLinkTransactionExecutor transaction;
    private final AuthorizeStaffTenantActionUseCase authority;
    private final IsTenantMembershipOperationallyActiveUseCase memberships;
    private final FindTenantOperationalStateUseCase tenants;

    /** Requires the supplied owner contracts. */
    public CustomerDirectoryService(CustomerDirectoryRepository customers, CustomerLinkTransactionExecutor transaction,
            AuthorizeStaffTenantActionUseCase authority, IsTenantMembershipOperationallyActiveUseCase memberships,
            FindTenantOperationalStateUseCase tenants) {
        this.customers = Objects.requireNonNull(customers);
        this.transaction = Objects.requireNonNull(transaction);
        this.authority = Objects.requireNonNull(authority);
        this.memberships = Objects.requireNonNull(memberships);
        this.tenants = Objects.requireNonNull(tenants);
    }

    @Override public Established establish(UUID actor, UUID tenantId, UUID customerId, String reference,
            UUID correlationId) {
        Objects.requireNonNull(customerId);
        Objects.requireNonNull(correlationId);
        requireReference(reference);
        return transaction.execute(() -> {
            require(actor, tenantId, PermissionCode.CUSTOMERS_MANAGE);
            var createdAt = customers.insert(tenantId, customerId, reference);
            if (createdAt.isPresent()) {
                customers.appendEstablished(tenantId, customerId, actor, correlationId);
                return new Established(new Customer(customerId, reference, createdAt.get(), false), true);
            }
            // No row by this key means the insert met the reference of another Customer.
            var existing = customers.find(tenantId, customerId).orElseThrow(CustomerReferenceInUseException::new);
            if (!existing.reference().equals(reference)) {
                throw new CustomerStateConflictException();
            }
            return new Established(existing, false);
        });
    }

    @Override public Customer view(UUID actor, UUID tenantId, UUID customerId) {
        Objects.requireNonNull(customerId);
        require(actor, tenantId, PermissionCode.CUSTOMERS_VIEW);
        return customers.find(tenantId, customerId).orElseThrow(CustomerNotFoundException::new);
    }

    @Override public Page list(UUID actor, UUID tenantId, UUID afterId, String reference, int limit) {
        if (limit < 1 || limit > 100 || (reference != null && afterId != null)) {
            throw new IllegalArgumentException("Invalid Customer page request");
        }
        if (reference != null) {
            requireReference(reference);
        }
        require(actor, tenantId, PermissionCode.CUSTOMERS_VIEW);
        // One row beyond the page tells whether another page exists.
        var rows = customers.page(tenantId, afterId, reference, limit + 1);
        if (rows.size() <= limit) {
            return new Page(rows, null);
        }
        var items = rows.subList(0, limit);
        return new Page(items, items.getLast().customerId());
    }

    /** Active membership, ACTIVE Tenant and the permission, before any Customer is read or written. */
    private void require(UUID actor, UUID tenantId, PermissionCode permission) {
        Objects.requireNonNull(actor);
        Objects.requireNonNull(tenantId);
        if (!memberships.isOperationallyActive(new IsTenantMembershipOperationallyActiveQuery(actor, tenantId))
                || tenants.find(new FindTenantOperationalStateQuery(tenantId)).orElse(null) != TenantOperationalState.ACTIVE
                || authority.authorize(actor, tenantId, permission) != AuthorizationDecision.ALLOW) {
            throw new CustomerDirectoryDeniedException();
        }
    }

    private static void requireReference(String reference) {
        if (reference == null || !REFERENCE.matcher(reference).matches()) {
            throw new IllegalArgumentException("Invalid Customer reference");
        }
    }
}
