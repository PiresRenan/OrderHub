package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.List;
import java.util.UUID;

/**
 * One page of the Organizations the caller administers. The page can be short or empty while the cursor is not
 * null, because Organizations that are not ACTIVE are filtered after the scan and still advance the cursor.
 *
 * @param items the ACTIVE Organizations of the scanned range, by identifier
 * @param nextAfterId cursor for the following page, or null only when the scan reached the end
 */
public record AdministeredOrganizationPage(List<AdministeredOrganization> items, UUID nextAfterId) {
    public AdministeredOrganizationPage {
        items = List.copyOf(items);
    }
}
