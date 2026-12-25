package io.github.piresrenan.orderhub.analytics.application.port.in.erasure;

import java.util.List;
import java.util.UUID;

/** Removes the analytical pseudonyms of a person. Runs inside the caller's transaction. */
public interface EraseAnalyticalPseudonymsUseCase {

    /**
     * Removes every pseudonym of the operational subjects, in any Tenant, so their facts point to nobody.
     *
     * @return the number of pseudonyms removed
     */
    int erasePseudonyms(List<UUID> operationalSubjectIds);
}
