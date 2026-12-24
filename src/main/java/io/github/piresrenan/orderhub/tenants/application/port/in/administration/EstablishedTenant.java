package io.github.piresrenan.orderhub.tenants.application.port.in.administration;

/**
 * Outcome of establishing a Tenant under a client-chosen identifier.
 *
 * @param tenant the stored Tenant
 * @param created true when this request created it, false when it already existed with the same name
 */
public record EstablishedTenant(AdministrativeTenant tenant, boolean created) {
}
