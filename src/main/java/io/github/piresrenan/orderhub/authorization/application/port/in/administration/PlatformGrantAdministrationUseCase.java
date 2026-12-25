package io.github.piresrenan.orderhub.authorization.application.port.in.administration;

import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;

/**
 * Grants and revokes Platform permissions under the rules of ADR-0031. Each call is one transaction holding the
 * authority rows it decides on, and writes its evidence in it. A refused call writes nothing.
 */
public interface PlatformGrantAdministrationUseCase {

    /** What one call decided. */
    enum Outcome {
        /** The wanted state was reached by a change. */
        APPLIED,
        /** The wanted state already held. */
        NO_CHANGE,
        /** The actor lacks the authority, or targets itself in a grant. */
        DENIED,
        /** The target cannot receive the grant, or does not exist. */
        TARGET_NOT_FOUND,
        /** The revocation would leave the permission without a holder who can sign in. */
        LAST_HOLDER
    }

    /**
     * Grants one Platform permission.
     *
     * @param actorUserId authenticated actor, which must hold PLATFORM_GRANTS_MANAGE and the permission
     * @param targetUserId the User receiving it, never the actor
     * @param permission a Platform permission
     * @param correlationId correlation of the evidence
     * @param targetCanSignIn asked only once the actor is known to hold the authority
     * @return the decision
     */
    Outcome grant(UUID actorUserId, UUID targetUserId, PermissionCode permission, UUID correlationId,
            BooleanSupplier targetCanSignIn);

    /**
     * Revokes one Platform permission.
     *
     * @param actorUserId authenticated actor, which must hold PLATFORM_GRANTS_MANAGE
     * @param targetUserId the User losing it, possibly the actor
     * @param permission a Platform permission
     * @param correlationId correlation of the evidence
     * @param targetExists asked only once the actor is known to hold the authority
     * @param canSignIn asked about the other holders, until one can sign in
     * @return the decision
     */
    Outcome revoke(UUID actorUserId, UUID targetUserId, PermissionCode permission, UUID correlationId,
            BooleanSupplier targetExists, Predicate<UUID> canSignIn);
}
