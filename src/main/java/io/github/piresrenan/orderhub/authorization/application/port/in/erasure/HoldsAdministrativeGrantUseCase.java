package io.github.piresrenan.orderhub.authorization.application.port.in.erasure;

import java.util.UUID;

/** Tells whether a person still holds administrative authority. Runs inside the caller's transaction. */
public interface HoldsAdministrativeGrantUseCase {

    /** Stops grant changes until the transaction ends and tells whether the User holds any administrative grant. */
    boolean holdsAnyGrant(UUID userId);
}
