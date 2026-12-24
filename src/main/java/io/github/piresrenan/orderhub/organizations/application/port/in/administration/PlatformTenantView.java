package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.UUID;

/**
 * A Tenant as the Platform sees it.
 *
 * @param id Tenant identifier
 * @param name Tenant name
 * @param status Tenant lifecycle status
 * @param organizationId owning Organization, or null while the Tenant is unattached
 */
public record PlatformTenantView(UUID id, String name, String status, UUID organizationId) {
}
