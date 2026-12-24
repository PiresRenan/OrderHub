package io.github.piresrenan.orderhub.tenants.application.service;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import io.github.piresrenan.orderhub.authorization.application.port.in.administration.AuthorizeAdministrativeActionUseCase;
import io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeGrant;
import io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeScope;
import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import io.github.piresrenan.orderhub.tenants.application.model.TenantAdministrativeAuditAction;
import io.github.piresrenan.orderhub.tenants.application.model.TenantAdministrativeAuditEvidence;
import io.github.piresrenan.orderhub.tenants.application.model.TenantAdministrativeAuditOutcome;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.AdministrativeTenant;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.AdministrativeTenantPage;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.EstablishedTenant;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.PlatformTenantDirectoryUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.TenantAdministrationAccessDeniedException;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.TenantAdministrationConflictException;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.TenantAdministrationNotFoundException;
import io.github.piresrenan.orderhub.tenants.application.port.out.TenantAdministrativeAuditRepository;
import io.github.piresrenan.orderhub.tenants.application.port.out.TenantDirectoryRepository;
import io.github.piresrenan.orderhub.tenants.application.port.out.TenantTransactionExecutor;
import io.github.piresrenan.orderhub.tenants.domain.model.Tenant;
import io.github.piresrenan.orderhub.tenants.domain.model.TenantStatus;

/** Platform Tenant directory: keyset reads and creation that is safe to repeat (ADR-0024 operations 1 to 3). */
public final class TenantDirectoryService implements PlatformTenantDirectoryUseCase {
    private final AuthorizeAdministrativeActionUseCase authorization;
    private final TenantDirectoryRepository tenants;
    private final TenantTransactionExecutor transactions;
    private final TenantAdministrativeAuditRepository audit;
    private final Supplier<UUID> auditIds;

    /** Wires the directory to its ports. */
    public TenantDirectoryService(
            AuthorizeAdministrativeActionUseCase authorization,
            TenantDirectoryRepository tenants,
            TenantTransactionExecutor transactions,
            TenantAdministrativeAuditRepository audit,
            Supplier<UUID> auditIds) {
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.tenants = Objects.requireNonNull(tenants, "tenants");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.auditIds = Objects.requireNonNull(auditIds, "auditIds");
    }

    @Override
    public AdministrativeTenantPage list(UUID actorUserId, UUID afterId, int limit) {
        require(actorUserId);
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit");
        }
        var rows = tenants.findPage(afterId, limit + 1);
        var page = rows.stream().limit(limit).map(TenantDirectoryService::view).toList();
        return new AdministrativeTenantPage(page, rows.size() > limit ? page.getLast().id() : null);
    }

    @Override
    public AdministrativeTenant get(UUID actorUserId, UUID tenantId) {
        require(actorUserId);
        Objects.requireNonNull(tenantId, "tenantId");
        return tenants.find(tenantId).map(TenantDirectoryService::view)
                .orElseThrow(TenantAdministrationNotFoundException::new);
    }

    @Override
    public EstablishedTenant establish(UUID actorUserId, UUID tenantId, String name, UUID correlationId) {
        require(actorUserId);
        Objects.requireNonNull(correlationId, "correlationId");
        var requested = Tenant.create(tenantId, name);
        return transactions.execute(() -> {
            if (tenants.insertIfAbsent(requested)) {
                audit.append(new TenantAdministrativeAuditEvidence(auditIds.get(), actorUserId, tenantId,
                        TenantAdministrativeAuditAction.CREATE_TENANT, TenantAdministrativeAuditOutcome.APPLIED,
                        null, TenantStatus.ACTIVE, correlationId));
                return new EstablishedTenant(view(requested), true);
            }
            // The row exists, committed by another request: compare exactly, change nothing, record nothing.
            var existing = tenants.find(tenantId).orElseThrow(TenantAdministrationConflictException::new);
            if (!existing.name().equals(requested.name())) {
                throw new TenantAdministrationConflictException();
            }
            return new EstablishedTenant(view(existing), false);
        });
    }

    private void require(UUID actorUserId) {
        Objects.requireNonNull(actorUserId, "actorUserId");
        var required = new AdministrativeGrant(actorUserId, AdministrativeScope.platform(),
                PermissionCode.PLATFORM_TENANTS_MANAGE);
        if (authorization.authorize(required) != AuthorizationDecision.ALLOW) {
            throw new TenantAdministrationAccessDeniedException();
        }
    }

    private static AdministrativeTenant view(Tenant tenant) {
        return new AdministrativeTenant(tenant.id(), tenant.name(), tenant.status().name());
    }
}
