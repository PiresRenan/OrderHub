package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.List;
import java.util.UUID;

/**
 * One keyset page of grant holders.
 *
 * @param items the holders of the page, by User identifier
 * @param nextAfterUserId cursor for the following page, or null only when this page reached the end
 */
public record OrganizationGrantPage(List<OrganizationGrantHolder> items, UUID nextAfterUserId) {
    public OrganizationGrantPage {
        items = List.copyOf(items);
    }
}
