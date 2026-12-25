package io.github.piresrenan.orderhub.storefront.application.port.in;

import java.util.List;
import java.util.UUID;

/** The reads a Customer makes before ordering. */
public interface ReadStorefrontUseCase {

    /** Largest window of Variants one page examines. */
    int MAXIMUM_LIMIT = 100;

    /** One Customer account of the caller. */
    record Account(UUID customerId, String reference) {
    }

    /** One Variant that may be ordered, with its price now and whether one unit would be accepted now. */
    record Variant(UUID variantId, UUID productId, String sku, String productName, String variantName,
            long unitPriceMinorUnits, String currencyCode, boolean available) {
    }

    /** One page; only a null cursor says the walk has ended, an empty page does not. */
    record VariantPage(List<Variant> items, UUID nextAfterId) {
    }

    /** The Customer accounts of the User in the Tenant; the caller has already established the membership. */
    List<Account> accounts(UUID actorUserId, UUID tenantId);

    /**
     * Examines at most {@code limit} ACTIVE Variants after the cursor and returns those of ACTIVE Products that have a
     * price in the currency.
     *
     * @throws StorefrontAccessDeniedException when the actor may not read the catalog of that Customer
     */
    VariantPage variants(UUID actorUserId, UUID tenantId, UUID customerId, String currencyCode, UUID afterId,
            int limit);
}
