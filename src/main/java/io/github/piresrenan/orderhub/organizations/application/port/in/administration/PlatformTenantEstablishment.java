package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

/**
 * Outcome of establishing a Tenant under a client-chosen identifier.
 *
 * @param tenant the stored Tenant with its placement
 * @param created true when this request created it
 */
public record PlatformTenantEstablishment(PlatformTenantView tenant, boolean created) {
}
