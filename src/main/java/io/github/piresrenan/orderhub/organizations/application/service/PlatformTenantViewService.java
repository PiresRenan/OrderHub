package io.github.piresrenan.orderhub.organizations.application.service;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformTenantEstablishment;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformTenantPage;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformTenantView;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformTenantViewUseCase;
import io.github.piresrenan.orderhub.organizations.application.port.out.OrganizationTenantPlacementRepository;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.AdministrativeTenant;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.PlatformTenantDirectoryUseCase;

/** Composes the Tenants directory with the placement read; the authority check stays with Tenants. */
public final class PlatformTenantViewService implements PlatformTenantViewUseCase {
    private final PlatformTenantDirectoryUseCase directory;
    private final OrganizationTenantPlacementRepository placements;

    /** Wires the Tenants directory and the placement read. */
    public PlatformTenantViewService(PlatformTenantDirectoryUseCase directory,
            OrganizationTenantPlacementRepository placements) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.placements = Objects.requireNonNull(placements, "placements");
    }

    @Override
    public PlatformTenantPage list(UUID actorUserId, UUID afterId, int limit) {
        var page = directory.list(actorUserId, afterId, limit);
        var placed = placements(page.items().stream().map(AdministrativeTenant::id).toList());
        return new PlatformTenantPage(
                page.items().stream().map(tenant -> view(tenant, placed.get(tenant.id()))).toList(),
                page.nextAfterId());
    }

    @Override
    public PlatformTenantView get(UUID actorUserId, UUID tenantId) {
        var tenant = directory.get(actorUserId, tenantId);
        return view(tenant, placements(java.util.List.of(tenantId)).get(tenantId));
    }

    @Override
    public PlatformTenantEstablishment establish(UUID actorUserId, UUID tenantId, String name, UUID correlationId) {
        var established = directory.establish(actorUserId, tenantId, name, correlationId);
        var tenant = established.tenant();
        return new PlatformTenantEstablishment(
                view(tenant, placements(java.util.List.of(tenant.id())).get(tenant.id())), established.created());
    }

    private Map<UUID, UUID> placements(Collection<UUID> tenantIds) {
        return tenantIds.isEmpty() ? Map.of() : placements.findOrganizationIds(tenantIds);
    }

    private static PlatformTenantView view(AdministrativeTenant tenant, UUID organizationId) {
        return new PlatformTenantView(tenant.id(), tenant.name(), tenant.status(), organizationId);
    }
}
