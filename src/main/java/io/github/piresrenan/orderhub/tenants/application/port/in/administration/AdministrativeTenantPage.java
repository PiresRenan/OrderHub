package io.github.piresrenan.orderhub.tenants.application.port.in.administration;

import java.util.List;
import java.util.UUID;

/**
 * One keyset page of Tenants.
 *
 * @param items the Tenants of the page, in identifier order
 * @param nextAfterId cursor for the following page, or null only when this page reached the end
 */
public record AdministrativeTenantPage(List<AdministrativeTenant> items, UUID nextAfterId) {
    public AdministrativeTenantPage {
        items = List.copyOf(items);
    }
}
