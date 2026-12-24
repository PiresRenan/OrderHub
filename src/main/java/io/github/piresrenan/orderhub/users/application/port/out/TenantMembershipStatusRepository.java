package io.github.piresrenan.orderhub.users.application.port.out;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Batch read of membership statuses by the Tenant-scoped unique key. */
public interface TenantMembershipStatusRepository {

    /**
     * Reads the statuses of the given Users in the Tenant with one statement.
     *
     * @param tenantId the Tenant
     * @param userIds the Users
     * @return status by User
     */
    Map<UUID, String> findStatuses(UUID tenantId, Collection<UUID> userIds);
}
