package io.github.piresrenan.orderhub.organizations.application.service;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import io.github.piresrenan.orderhub.authorization.application.port.in.administration.AdministrativeGrantReadUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.in.administration.AuthorizeAdministrativeActionUseCase;
import io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeGrant;
import io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeScope;
import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import io.github.piresrenan.orderhub.organizations.application.model.OrganizationAdministrativeAuditAction;
import io.github.piresrenan.orderhub.organizations.application.model.OrganizationAdministrativeAuditEvidence;
import io.github.piresrenan.orderhub.organizations.application.model.OrganizationAdministrativeAuditOutcome;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministeredOrganization;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministeredOrganizationPage;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeCapabilities;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeConflictException;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeOrganization;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeOrganizationReadUseCase;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeTargetNotFoundException;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.OrganizationEstablishment;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.OrganizationGrantHolder;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.OrganizationGrantPage;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformAdministrationAccessDeniedException;
import io.github.piresrenan.orderhub.organizations.application.port.out.OrganizationAdministrativeAuditRepository;
import io.github.piresrenan.orderhub.organizations.application.port.out.OrganizationDirectoryRepository;
import io.github.piresrenan.orderhub.organizations.application.port.out.OrganizationTransactionExecutor;
import io.github.piresrenan.orderhub.organizations.domain.model.Organization;
import io.github.piresrenan.orderhub.organizations.domain.model.OrganizationStatus;

/** Organization reads and retry-safe creation (ADR-0024 operations 9 to 13). */
public final class OrganizationDirectoryService implements AdministrativeOrganizationReadUseCase {
    private final AuthorizeAdministrativeActionUseCase authorization;
    private final AdministrativeGrantReadUseCase grants;
    private final OrganizationDirectoryRepository organizations;
    private final OrganizationTransactionExecutor transactions;
    private final OrganizationAdministrativeAuditRepository audit;
    private final Supplier<UUID> auditIds;

    /** Wires the directory to its ports. */
    public OrganizationDirectoryService(
            AuthorizeAdministrativeActionUseCase authorization,
            AdministrativeGrantReadUseCase grants,
            OrganizationDirectoryRepository organizations,
            OrganizationTransactionExecutor transactions,
            OrganizationAdministrativeAuditRepository audit,
            Supplier<UUID> auditIds) {
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.grants = Objects.requireNonNull(grants, "grants");
        this.organizations = Objects.requireNonNull(organizations, "organizations");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.auditIds = Objects.requireNonNull(auditIds, "auditIds");
    }

    @Override
    public AdministrativeOrganization get(UUID actorUserId, UUID organizationId) {
        require(actorUserId, PermissionCode.PLATFORM_ORGANIZATIONS_VIEW);
        Objects.requireNonNull(organizationId, "organizationId");
        return organizations.find(organizationId).map(OrganizationDirectoryService::view)
                .orElseThrow(AdministrativeTargetNotFoundException::new);
    }

    @Override
    public OrganizationEstablishment establish(UUID actorUserId, UUID organizationId, String name, UUID correlationId) {
        require(actorUserId, PermissionCode.PLATFORM_ORGANIZATIONS_MANAGE);
        Objects.requireNonNull(correlationId, "correlationId");
        var requested = Organization.create(organizationId, name);
        return transactions.execute(() -> {
            if (organizations.insertIfAbsent(requested)) {
                audit.append(new OrganizationAdministrativeAuditEvidence(auditIds.get(), actorUserId, organizationId, null,
                        OrganizationAdministrativeAuditAction.CREATE_ORGANIZATION,
                        OrganizationAdministrativeAuditOutcome.APPLIED, null, OrganizationStatus.ACTIVE,
                        null, null, correlationId));
                return new OrganizationEstablishment(view(requested), true);
            }
            // The row exists, committed by another request: compare exactly, change nothing, record nothing.
            var existing = organizations.find(organizationId).orElseThrow(AdministrativeConflictException::new);
            if (!existing.name().equals(requested.name())) {
                throw new AdministrativeConflictException();
            }
            return new OrganizationEstablishment(view(existing), false);
        });
    }

    @Override
    public OrganizationGrantPage grants(UUID actorUserId, UUID organizationId, UUID afterUserId, int limit) {
        require(actorUserId, PermissionCode.PLATFORM_ORGANIZATION_GRANTS_MANAGE);
        Objects.requireNonNull(organizationId, "organizationId");
        checkLimit(limit);
        if (organizations.find(organizationId).isEmpty()) {
            throw new AdministrativeTargetNotFoundException();
        }
        var page = grants.organizationGrantHolders(organizationId, afterUserId, limit);
        return new OrganizationGrantPage(
                page.holders().stream().map(holder -> new OrganizationGrantHolder(holder.userId(), holder.permissionCodes())).toList(),
                page.nextAfterUserId());
    }

    @Override
    public AdministeredOrganizationPage administered(UUID actorUserId, UUID afterId, int limit) {
        Objects.requireNonNull(actorUserId, "actorUserId");
        checkLimit(limit);
        var scan = grants.scanAdministeredOrganizations(actorUserId, afterId, limit);
        // Filtered rows still advance the cursor: it is the last scanned candidate, not the last returned item.
        var next = scan.hasMore() ? scan.organizationIds().getLast() : null;
        if (scan.organizationIds().isEmpty()) {
            return new AdministeredOrganizationPage(java.util.List.of(), next);
        }
        Map<UUID, Organization> active = organizations.findActive(scan.organizationIds()).stream()
                .collect(Collectors.toMap(Organization::id, Function.identity()));
        var items = scan.organizationIds().stream().filter(active::containsKey)
                .map(id -> new AdministeredOrganization(id, active.get(id).name())).toList();
        return new AdministeredOrganizationPage(items, next);
    }

    @Override
    public AdministrativeCapabilities capabilities(UUID actorUserId) {
        Objects.requireNonNull(actorUserId, "actorUserId");
        var read = grants.capabilities(actorUserId);
        return new AdministrativeCapabilities(actorUserId, read.platformPermissions(), read.hasOrganizationGrants());
    }

    private void require(UUID actorUserId, PermissionCode permission) {
        Objects.requireNonNull(actorUserId, "actorUserId");
        var required = new AdministrativeGrant(actorUserId, AdministrativeScope.platform(), permission);
        if (authorization.authorize(required) != AuthorizationDecision.ALLOW) {
            throw new PlatformAdministrationAccessDeniedException();
        }
    }

    private static void checkLimit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit");
        }
    }

    private static AdministrativeOrganization view(Organization organization) {
        return new AdministrativeOrganization(organization.id(), organization.name(), organization.status().name());
    }
}
