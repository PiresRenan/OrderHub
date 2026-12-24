package io.github.piresrenan.orderhub.authorization.application.service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.authorization.application.port.in.provisioning.ReadTenantRolesUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.out.TenantRoleReadRepository;

/** Reads roles with one statement per call and one extra row to detect the end. */
public final class ReadTenantRolesService implements ReadTenantRolesUseCase {
    private static final String TENANT_PROTECTED = "TENANT_PROTECTED";
    private static final String TENANT_GOVERNANCE = "TENANT_GOVERNANCE";

    private final TenantRoleReadRepository roles;

    /** Wires the repository. */
    public ReadTenantRolesService(TenantRoleReadRepository roles) {
        this.roles = Objects.requireNonNull(roles, "roles");
    }

    @Override
    public Map<UUID, List<String>> roleCodes(UUID tenantId, Collection<UUID> userIds) {
        Objects.requireNonNull(tenantId, "tenantId");
        return userIds.isEmpty() ? Map.of() : roles.roleCodes(tenantId, userIds);
    }

    @Override
    public RolePage roles(UUID tenantId, String afterCode, int limit) {
        Objects.requireNonNull(tenantId, "tenantId");
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit");
        }
        var rows = roles.roles(tenantId, afterCode, limit + 1);
        var page = rows.stream().limit(limit)
                .map(row -> new Role(row.code(), row.authorityBand(),
                        TENANT_PROTECTED.equals(row.mutability()) || TENANT_GOVERNANCE.equals(row.authorityBand())))
                .toList();
        return new RolePage(page, rows.size() > limit ? page.getLast().code() : null);
    }
}
