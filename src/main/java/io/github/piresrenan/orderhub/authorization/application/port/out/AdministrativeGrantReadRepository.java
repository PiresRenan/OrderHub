package io.github.piresrenan.orderhub.authorization.application.port.out;

import java.util.List;
import java.util.UUID;

/** Keyset reads of administrative grants, each in one statement. */
public interface AdministrativeGrantReadRepository {

    /**
     * Reads the Platform permissions of a User and whether any Organization-scope grant exists.
     *
     * @param userId the User
     * @return the capabilities row
     */
    CapabilitiesRow capabilities(UUID userId);

    /**
     * Reads grant holders of one Organization grouped by User.
     *
     * @param organizationId the Organization
     * @param afterUserId exclusive cursor, or null
     * @param limit number of rows to read
     * @return holders in User identifier order
     */
    List<HolderRow> holders(UUID organizationId, UUID afterUserId, int limit);

    /**
     * Platform grant holders after a cursor, at most {@code limit} of them.
     *
     * @param afterUserId exclusive cursor, or null
     * @param limit number of rows to return
     * @return the holders by User identifier
     */
    List<HolderRow> platformHolders(UUID afterUserId, int limit);

    /**
     * Reads the distinct Organizations of a User's grants.
     *
     * @param userId the User
     * @param afterId exclusive cursor, or null
     * @param limit number of rows to read
     * @return Organization identifiers in order
     */
    List<UUID> organizationIds(UUID userId, UUID afterId, int limit);

    /**
     * Capabilities of a User.
     *
     * @param platformPermissions Platform permission codes, sorted
     * @param hasOrganizationGrants whether an Organization-scope grant exists
     */
    record CapabilitiesRow(List<String> platformPermissions, boolean hasOrganizationGrants) {
    }

    /**
     * One holder of Organization grants.
     *
     * @param userId the holder
     * @param permissionCodes codes held, sorted
     */
    record HolderRow(UUID userId, List<String> permissionCodes) {
    }
}
