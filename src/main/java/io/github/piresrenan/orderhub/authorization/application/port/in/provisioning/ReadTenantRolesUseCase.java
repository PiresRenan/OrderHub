package io.github.piresrenan.orderhub.authorization.application.port.in.provisioning;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reads of Tenant roles that completing a Staff provisioning request needs (ADR-0024 operations 4 and 8). */
public interface ReadTenantRolesUseCase {

    /** Largest page the role catalog returns. */
    int MAX_LIMIT = 100;

    /**
     * Reads the codes of the Tenant roles assigned to each User, in one statement.
     *
     * @param tenantId the Tenant
     * @param userIds the Users of one page
     * @return sorted role codes by User; a User without a role has no entry
     */
    Map<UUID, List<String>> roleCodes(UUID tenantId, Collection<UUID> userIds);

    /**
     * Lists the roles a provisioning request may name: the Tenant's own roles and the system roles that are not
     * locked, merged by code, in one statement.
     *
     * @param tenantId the Tenant
     * @param afterCode exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page
     */
    RolePage roles(UUID tenantId, String afterCode, int limit);

    /**
     * One assignable role.
     *
     * @param code role code
     * @param authorityBand authority band of the role
     * @param privileged true for a TENANT_PROTECTED role or one of the TENANT_GOVERNANCE band, as delegation policy defines
     */
    record Role(String code, String authorityBand, boolean privileged) {
    }

    /**
     * A page of roles.
     *
     * @param roles the roles of the page, by code
     * @param nextAfterCode cursor of the next page, or null at the end
     */
    record RolePage(List<Role> roles, String nextAfterCode) {
        public RolePage {
            roles = List.copyOf(roles);
        }
    }
}
