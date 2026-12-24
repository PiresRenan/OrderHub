package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.UUID;

/**
 * Platform reads and retry-safe creation of Tenants with their Organization placement (ADR-0024 operations 1 to 3).
 * Tenants owns the rows; Organizations adds the placement in one read for the whole page.
 */
public interface PlatformTenantViewUseCase {

    /**
     * Lists Tenants by identifier, each with its placement.
     *
     * @param actorUserId authenticated actor
     * @param afterId exclusive cursor, or null
     * @param limit page size, 1 to 100
     * @return one page
     */
    PlatformTenantPage list(UUID actorUserId, UUID afterId, int limit);

    /**
     * Reads one Tenant with its placement.
     *
     * @param actorUserId authenticated actor
     * @param tenantId Tenant identifier
     * @return the Tenant view
     */
    PlatformTenantView get(UUID actorUserId, UUID tenantId);

    /**
     * Creates the Tenant under the identifier or returns the identical existing one.
     *
     * @param actorUserId authenticated actor
     * @param tenantId client-chosen identifier
     * @param name requested name
     * @param correlationId evidence correlation
     * @return the stored view and whether it was created now
     */
    PlatformTenantEstablishment establish(UUID actorUserId, UUID tenantId, String name, UUID correlationId);
}
