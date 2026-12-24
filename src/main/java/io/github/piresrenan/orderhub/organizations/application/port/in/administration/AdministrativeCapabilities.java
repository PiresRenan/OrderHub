package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.List;
import java.util.UUID;

/**
 * What the caller may administer, for presentation only; never an authority.
 *
 * @param userId the caller's own internal User identifier
 * @param platformPermissions Platform permission codes the caller holds, sorted
 * @param hasOrganizationGrants whether the caller holds a grant in at least one Organization
 */
public record AdministrativeCapabilities(UUID userId, List<String> platformPermissions, boolean hasOrganizationGrants) {
    public AdministrativeCapabilities {
        platformPermissions = List.copyOf(platformPermissions);
    }
}
