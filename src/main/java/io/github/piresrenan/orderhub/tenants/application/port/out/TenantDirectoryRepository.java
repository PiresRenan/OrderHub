package io.github.piresrenan.orderhub.tenants.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.github.piresrenan.orderhub.tenants.domain.model.Tenant;

/** Tenant reads by key and creation that never raises on a repeated identifier. */
public interface TenantDirectoryRepository {

    /**
     * Reads Tenants in identifier order with one statement.
     *
     * @param afterId exclusive cursor, or null for the first page
     * @param limit number of rows to read
     * @return at most {@code limit} Tenants
     */
    List<Tenant> findPage(UUID afterId, int limit);

    /**
     * Reads one Tenant.
     *
     * @param tenantId Tenant identifier
     * @return the Tenant when present
     */
    Optional<Tenant> find(UUID tenantId);

    /**
     * Inserts the Tenant unless its identifier exists, in one statement.
     *
     * @param tenant Tenant to insert
     * @return true when this call inserted the row
     */
    boolean insertIfAbsent(Tenant tenant);
}
