package io.github.piresrenan.orderhub.authorization.application.port.out;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tenant role reads, each in one statement. */
public interface TenantRoleReadRepository {

    /**
     * Reads Tenant role codes of the given Users.
     *
     * @param tenantId the Tenant
     * @param userIds the Users
     * @return sorted codes by User
     */
    Map<UUID, List<String>> roleCodes(UUID tenantId, Collection<UUID> userIds);

    /**
     * Reads assignable roles by code: the Tenant's roles united with the unlocked system roles.
     *
     * @param tenantId the Tenant
     * @param afterCode exclusive cursor, or null
     * @param limit number of rows to read
     * @return rows by code
     */
    List<RoleRow> roles(UUID tenantId, String afterCode, int limit);

    /**
     * One role row.
     *
     * @param code role code
     * @param authorityBand authority band
     * @param mutability mutability class
     */
    record RoleRow(String code, String authorityBand, String mutability) {
    }
}
