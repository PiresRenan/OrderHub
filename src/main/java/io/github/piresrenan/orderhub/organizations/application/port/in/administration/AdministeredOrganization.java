package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.UUID;

/**
 * An ACTIVE Organization the caller holds a grant in.
 *
 * @param id Organization identifier
 * @param name Organization name
 */
public record AdministeredOrganization(UUID id, String name) {
}
