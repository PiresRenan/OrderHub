package io.github.piresrenan.orderhub.organizations.application.port.out;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.github.piresrenan.orderhub.organizations.domain.model.Organization;

/** Point reads, an ACTIVE batch read and creation that never raises on a repeated identifier. */
public interface OrganizationDirectoryRepository {

    /**
     * Reads one Organization.
     *
     * @param organizationId Organization identifier
     * @return the Organization when present
     */
    Optional<Organization> find(UUID organizationId);

    /**
     * Inserts the Organization unless its identifier exists, in one statement.
     *
     * @param organization Organization to insert
     * @return true when this call inserted the row
     */
    boolean insertIfAbsent(Organization organization);

    /**
     * Reads the ACTIVE Organizations among the given identifiers with one statement.
     *
     * @param organizationIds identifiers to look up
     * @return the ACTIVE Organizations; absent and suspended ones have no entry
     */
    List<Organization> findActive(Collection<UUID> organizationIds);
}
