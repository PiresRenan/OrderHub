package io.github.piresrenan.orderhub.workforce.application.port.in.erasure;

import java.util.List;
import java.util.UUID;

/** Gives the Staff identifiers of a person and removes their labels. Runs inside the caller's transaction. */
public interface EraseStaffPersonDataUseCase {

    /** Every Staff identifier of the User, in any Tenant. */
    List<UUID> staffIdsOf(UUID userId);

    /**
     * Removes any Staff label of the User or of an invitation the User consumed.
     *
     * @return the number of labels removed
     */
    int eraseLabels(UUID userId);
}
