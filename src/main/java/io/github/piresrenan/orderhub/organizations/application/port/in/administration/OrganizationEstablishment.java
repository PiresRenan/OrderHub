package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

/**
 * Outcome of establishing an Organization under a client-chosen identifier.
 *
 * @param organization the stored Organization
 * @param created true when this request created it, false when it already existed with the same name
 */
public record OrganizationEstablishment(AdministrativeOrganization organization, boolean created) {
}
