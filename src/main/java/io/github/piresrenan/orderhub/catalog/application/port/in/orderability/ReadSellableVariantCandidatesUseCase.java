package io.github.piresrenan.orderhub.catalog.application.port.in.orderability;

import java.util.List;
import java.util.UUID;

/**
 * Walks the ACTIVE Variants of a Tenant by identifier, without locking, for a listing of what may be ordered.
 */
@FunctionalInterface
public interface ReadSellableVariantCandidatesUseCase {

    /** One ACTIVE Variant and whether its Product is ACTIVE too. */
    record Candidate(UUID variantId, UUID productId, String sku, String productName, String variantName,
            boolean productActive) {
    }

    /**
     * Returns at most {@code rows} ACTIVE Variants of the Tenant, ordered by identifier.
     *
     * @param tenantId Tenant that owns the Variants
     * @param afterId exclusive cursor, or {@code null} to start
     * @param rows most rows to read
     * @return the candidates, those of Products that are not ACTIVE included
     */
    List<Candidate> candidates(UUID tenantId, UUID afterId, int rows);
}
