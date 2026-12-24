package io.github.piresrenan.orderhub.tenants.application.port.in.administration;

import java.util.UUID;

/** Platform reads of Tenants and retry-safe creation under a client-chosen identifier (ADR-0024). */
public interface PlatformTenantDirectoryUseCase {

    /** Largest page the directory returns. */
    int MAX_LIMIT = 100;

    /**
     * Lists Tenants by identifier. The actor must hold PLATFORM_TENANTS_MANAGE, checked before any read.
     *
     * @param actorUserId authenticated actor
     * @param afterId exclusive cursor, or null for the first page
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page
     */
    AdministrativeTenantPage list(UUID actorUserId, UUID afterId, int limit);

    /**
     * Reads one Tenant. The actor must hold PLATFORM_TENANTS_MANAGE, checked before the lookup.
     *
     * @param actorUserId authenticated actor
     * @param tenantId Tenant identifier
     * @return the Tenant
     * @throws TenantAdministrationNotFoundException when the authorized lookup finds nothing
     */
    AdministrativeTenant get(UUID actorUserId, UUID tenantId);

    /**
     * Creates the Tenant when the identifier is free, returns it unchanged when it exists with the same name.
     *
     * @param actorUserId authenticated actor
     * @param tenantId client-chosen identifier
     * @param name requested name, normalized with {@code String.strip()}
     * @param correlationId evidence correlation
     * @return the stored Tenant and whether this request created it
     * @throws TenantAdministrationConflictException when it exists with another name
     */
    EstablishedTenant establish(UUID actorUserId, UUID tenantId, String name, UUID correlationId);
}
