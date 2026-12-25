package io.github.piresrenan.orderhub.inventory.application.port.in;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Says which Variants an Order of one unit would be accepted for now. It reserves nothing and locks nothing, so it is
 * a hint: an Order placed later decides again.
 */
@FunctionalInterface
public interface ReadUnitAvailabilityUseCase {

    /**
     * Applies the rule of Order commitment to one unit of each Variant.
     *
     * @param tenantId Tenant that owns the Variants
     * @param variantIds Variants to check
     * @return the Variants of the request an Order of one unit would be accepted for
     */
    Set<UUID> availableForOneUnit(UUID tenantId, Collection<UUID> variantIds);
}
