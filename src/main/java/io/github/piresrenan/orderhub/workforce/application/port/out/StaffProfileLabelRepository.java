package io.github.piresrenan.orderhub.workforce.application.port.out;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** The Staff profiles that hold a label, for the retention sweep of ADR-0027. */
public interface StaffProfileLabelRepository {

    /** A labelled profile; the pair is also the position of the sweep. */
    record LabelledProfile(UUID tenantId, UUID userId) {
    }

    /**
     * Reads labelled profiles of any Tenant in the order of {@code (userId, tenantId)}, which is the order of the
     * existing unique index on the profiles.
     *
     * @param after the position already swept, or {@code null} to start from the beginning
     * @param limit the most profiles to return
     * @return the profiles after that position
     */
    List<LabelledProfile> findAfter(LabelledProfile after, int limit);

    /**
     * Erases the labels of these Users in one Tenant.
     *
     * @return the number of profiles changed
     */
    int erase(UUID tenantId, Collection<UUID> userIds);
}
