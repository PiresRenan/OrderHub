package io.github.piresrenan.orderhub.storefront.application.service;

import java.util.List;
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
import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.ReadBasePricesUseCase;
import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.ReadSellableVariantCandidatesUseCase;
import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.ReadSellableVariantCandidatesUseCase.Candidate;
import io.github.piresrenan.orderhub.customers.application.port.in.CustomerAccountBindingResolution;
import io.github.piresrenan.orderhub.customers.application.port.in.ListOwnCustomerAccountsUseCase;
import io.github.piresrenan.orderhub.customers.application.port.in.ResolveCustomerAccountBindingUseCase;
import io.github.piresrenan.orderhub.inventory.application.port.in.ReadUnitAvailabilityUseCase;
import io.github.piresrenan.orderhub.storefront.application.port.in.ReadStorefrontUseCase;
import io.github.piresrenan.orderhub.storefront.application.port.in.StorefrontAccessDeniedException;

/**
 * Composes Catalog, Inventory and account links. A page costs one statement for the link, one for the window of
 * Variants, one for the prices and one for availability, whatever its size.
 */
public final class ReadStorefrontService implements ReadStorefrontUseCase {

    private final ResolveCustomerAccountBindingUseCase bindings;
    private final ListOwnCustomerAccountsUseCase accounts;
    private final AuthorizeCustomerOwnedResourceActionUseCase authorization;
    private final ReadSellableVariantCandidatesUseCase candidates;
    private final ReadBasePricesUseCase prices;
    private final ReadUnitAvailabilityUseCase availability;

    /** Requires the owner contracts it composes. */
    public ReadStorefrontService(ResolveCustomerAccountBindingUseCase bindings,
            ListOwnCustomerAccountsUseCase accounts, AuthorizeCustomerOwnedResourceActionUseCase authorization,
            ReadSellableVariantCandidatesUseCase candidates, ReadBasePricesUseCase prices,
            ReadUnitAvailabilityUseCase availability) {
        this.bindings = Objects.requireNonNull(bindings);
        this.accounts = Objects.requireNonNull(accounts);
        this.authorization = Objects.requireNonNull(authorization);
        this.candidates = Objects.requireNonNull(candidates);
        this.prices = Objects.requireNonNull(prices);
        this.availability = Objects.requireNonNull(availability);
    }

    @Override
    public List<Account> accounts(UUID actorUserId, UUID tenantId) {
        return accounts.accounts(tenantId, actorUserId).stream()
                .map(account -> new Account(account.customerId(), account.reference()))
                .toList();
    }

    @Override
    public VariantPage variants(UUID actorUserId, UUID tenantId, UUID customerId, String currencyCode, UUID afterId,
            int limit) {
        if (limit < 1 || limit > MAXIMUM_LIMIT) {
            throw new IllegalArgumentException("Invalid page size");
        }
        requireCatalogAccess(actorUserId, tenantId, customerId);

        // One row beyond the window tells whether there is more to examine.
        var rows = candidates.candidates(tenantId, afterId, limit + 1);
        var window = rows.stream().limit(limit).toList();
        var next = rows.size() > limit ? window.getLast().variantId() : null;

        var sellable = window.stream().filter(Candidate::productActive).toList();
        var priced = prices.basePrices(tenantId, currencyCode,
                sellable.stream().map(Candidate::variantId).toList());
        var available = availability.availableForOneUnit(tenantId, priced.keySet());

        var items = sellable.stream()
                .filter(candidate -> priced.containsKey(candidate.variantId()))
                .map(candidate -> new Variant(candidate.variantId(), candidate.productId(), candidate.sku(),
                        candidate.productName(), candidate.variantName(), priced.get(candidate.variantId()),
                        currencyCode, available.contains(candidate.variantId())))
                .toList();
        return new VariantPage(items, next);
    }

    /** The permission and the exact account link, before any Catalog read. */
    private void requireCatalogAccess(UUID actorUserId, UUID tenantId, UUID customerId) {
        var scope = new TenantAuthorizationScope(tenantId);
        Set<AuthorizationRelationship> relationships =
                bindings.resolve(tenantId, customerId, actorUserId) == CustomerAccountBindingResolution.BOUND
                        ? Set.of(AuthorizationRelationship.RESOURCE_OWNER)
                        : Set.of();
        var decision = authorization.authorize(
                new TenantAuthorizationRequest(actorUserId, AuthorizationPersona.CUSTOMER, scope,
                        PermissionCode.CUSTOMER_CATALOG_VIEW),
                new RelationshipAuthorizationContext(actorUserId, AuthorizationPersona.CUSTOMER, scope,
                        relationships));
        if (decision != AuthorizationDecision.ALLOW) {
            throw new StorefrontAccessDeniedException();
        }
    }
}
