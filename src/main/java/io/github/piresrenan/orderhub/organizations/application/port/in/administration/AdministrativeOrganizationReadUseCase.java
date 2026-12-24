package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.UUID;

/** Organization reads, retry-safe creation, grant listing, discovery and capabilities (ADR-0024 operations 9 to 13). */
public interface AdministrativeOrganizationReadUseCase {

    /** Largest page any read returns. */
    int MAX_LIMIT = 100;

    /**
     * Reads one Organization. The actor must hold PLATFORM_ORGANIZATIONS_VIEW, checked before the lookup.
     *
     * @param actorUserId authenticated actor
     * @param organizationId Organization identifier
     * @return the Organization
     * @throws AdministrativeTargetNotFoundException when the authorized lookup finds nothing
     */
    AdministrativeOrganization get(UUID actorUserId, UUID organizationId);

    /**
     * Creates the Organization when the identifier is free, returns it when it exists with the same name. The
     * actor must hold PLATFORM_ORGANIZATIONS_MANAGE, checked before any lookup.
     *
     * @param actorUserId authenticated actor
     * @param organizationId client-chosen identifier
     * @param name requested name
     * @param correlationId evidence correlation
     * @return the stored Organization and whether this request created it
     * @throws AdministrativeConflictException when it exists with another name
     */
    OrganizationEstablishment establish(UUID actorUserId, UUID organizationId, String name, UUID correlationId);

    /**
     * Lists the grant holders of one Organization. The actor must hold PLATFORM_ORGANIZATION_GRANTS_MANAGE.
     *
     * @param actorUserId authenticated actor
     * @param organizationId Organization identifier
     * @param afterUserId exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page
     * @throws AdministrativeTargetNotFoundException when the authorized lookup finds no Organization
     */
    OrganizationGrantPage grants(UUID actorUserId, UUID organizationId, UUID afterUserId, int limit);

    /**
     * Lists the ACTIVE Organizations in which the caller holds a grant. Self-scoped: no permission is required.
     *
     * @param actorUserId authenticated actor
     * @param afterId exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page, possibly short or empty with a cursor
     */
    AdministeredOrganizationPage administered(UUID actorUserId, UUID afterId, int limit);

    /**
     * Reads the caller's own administrative capabilities.
     *
     * @param actorUserId authenticated actor
     * @return the capabilities
     */
    AdministrativeCapabilities capabilities(UUID actorUserId);
}
