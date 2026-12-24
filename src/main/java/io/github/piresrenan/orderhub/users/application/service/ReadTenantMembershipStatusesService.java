package io.github.piresrenan.orderhub.users.application.service;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.users.application.port.in.ReadTenantMembershipStatusesUseCase;
import io.github.piresrenan.orderhub.users.application.port.out.TenantMembershipStatusRepository;

/** Delegates the batch read; an empty page costs no statement. */
public final class ReadTenantMembershipStatusesService implements ReadTenantMembershipStatusesUseCase {
    private final TenantMembershipStatusRepository statuses;

    /** Wires the repository. */
    public ReadTenantMembershipStatusesService(TenantMembershipStatusRepository statuses) {
        this.statuses = Objects.requireNonNull(statuses, "statuses");
    }

    @Override
    public Map<UUID, String> statuses(UUID tenantId, Collection<UUID> userIds) {
        Objects.requireNonNull(tenantId, "tenantId");
        return userIds.isEmpty() ? Map.of() : statuses.findStatuses(tenantId, userIds);
    }
}
