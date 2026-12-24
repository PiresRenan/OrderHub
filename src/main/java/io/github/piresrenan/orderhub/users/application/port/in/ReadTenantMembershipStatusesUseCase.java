package io.github.piresrenan.orderhub.users.application.port.in;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Reads the lifecycle status of Tenant memberships for a page of Users, in one statement (ADR-0024). */
public interface ReadTenantMembershipStatusesUseCase {

    /**
     * Reads the membership status of each User in the Tenant.
     *
     * @param tenantId the Tenant
     * @param userIds the Users of one page
     * @return the membership status by User; a User without a membership has no entry
     */
    Map<UUID, String> statuses(UUID tenantId, Collection<UUID> userIds);
}
