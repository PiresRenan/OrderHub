package io.github.piresrenan.orderhub.authorization.application.port.in.administration;

import java.util.List;
import java.util.UUID;

/**
 * Side-effect-free reads of durable administrative grants (ADR-0024). Callers decide who may ask; this contract
 * only reads, each operation with a fixed number of statements.
 */
public interface AdministrativeGrantReadUseCase {

    /** Largest page any read returns. */
    int MAX_LIMIT = 100;

    /**
     * The administrative capabilities of one User, in one statement.
     *
     * @param userId the User
     * @return Platform permission codes held and whether any Organization-scope grant exists
     */
    Capabilities capabilities(UUID userId);

    /**
     * The holders of grants in one Organization, one item per User, by User identifier.
     *
     * @param organizationId the Organization scope
     * @param afterUserId exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page
     */
    GrantHolderPage organizationGrantHolders(UUID organizationId, UUID afterUserId, int limit);

    /**
     * The holders of Platform grants, one item per User, by User identifier.
     *
     * @param afterUserId exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page
     */
    GrantHolderPage platformGrantHolders(UUID afterUserId, int limit);

    /**
     * The distinct Organizations in which one User holds a grant, by Organization identifier.
     *
     * @param userId the User
     * @param afterId exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return scanned identifiers and whether more remain after them
     */
    OrganizationScan scanAdministeredOrganizations(UUID userId, UUID afterId, int limit);

    /**
     * Platform capabilities of a User.
     *
     * @param platformPermissions Platform permission codes the User holds, sorted
     * @param hasOrganizationGrants whether the User holds at least one Organization-scope grant
     */
    record Capabilities(List<String> platformPermissions, boolean hasOrganizationGrants) {
        public Capabilities {
            platformPermissions = List.copyOf(platformPermissions);
        }
    }

    /**
     * One User holding grants in an Organization.
     *
     * @param userId the holder
     * @param permissionCodes the permission codes held, sorted
     */
    record GrantHolder(UUID userId, List<String> permissionCodes) {
        public GrantHolder {
            permissionCodes = List.copyOf(permissionCodes);
        }
    }

    /**
     * A page of grant holders.
     *
     * @param holders the holders of the page
     * @param nextAfterUserId cursor of the next page, or null at the end
     */
    record GrantHolderPage(List<GrantHolder> holders, UUID nextAfterUserId) {
        public GrantHolderPage {
            holders = List.copyOf(holders);
        }
    }

    /**
     * Organizations scanned for a User.
     *
     * @param organizationIds the scanned Organization identifiers, in order
     * @param hasMore whether the scan stopped because of the limit
     */
    record OrganizationScan(List<UUID> organizationIds, boolean hasMore) {
        public OrganizationScan {
            organizationIds = List.copyOf(organizationIds);
        }
    }
}
