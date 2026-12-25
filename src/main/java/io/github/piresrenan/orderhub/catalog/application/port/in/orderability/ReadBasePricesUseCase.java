package io.github.piresrenan.orderhub.catalog.application.port.in.orderability;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Reads the base prices an Order freezes.
 */
@FunctionalInterface
public interface ReadBasePricesUseCase {

    /**
     * Returns the base price, in minor units, of each requested Variant of the Tenant in one currency.
     *
     * @param tenantId Tenant that owns the Variants
     * @param currencyCode currency of the prices
     * @param variantIds requested Variants; repeated identifiers are allowed
     * @return price by Variant; a Variant without a price in that currency is absent
     */
    Map<UUID, Long> basePrices(UUID tenantId, String currencyCode, Collection<UUID> variantIds);
}
