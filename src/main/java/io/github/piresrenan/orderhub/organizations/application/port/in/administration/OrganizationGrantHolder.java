package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.List;
import java.util.UUID;

/**
 * One User holding administrative grants in an Organization.
 *
 * @param userId the holder
 * @param permissionCodes the permission codes the holder has in this Organization, sorted
 */
public record OrganizationGrantHolder(UUID userId, List<String> permissionCodes) {
    public OrganizationGrantHolder {
        permissionCodes = List.copyOf(permissionCodes);
    }
}
