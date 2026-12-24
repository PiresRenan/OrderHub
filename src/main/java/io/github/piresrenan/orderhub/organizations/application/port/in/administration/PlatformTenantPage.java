package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.List;
import java.util.UUID;

/**
 * One keyset page of Platform Tenant views.
 *
 * @param items the Tenants of the page, in identifier order
 * @param nextAfterId cursor for the following page, or null only when this page reached the end
 */
public record PlatformTenantPage(List<PlatformTenantView> items, UUID nextAfterId) {
    public PlatformTenantPage {
        items = List.copyOf(items);
    }
}
