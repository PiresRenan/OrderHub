package io.github.piresrenan.orderhub.users.application.port.in.erasure;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Removes the sign-in identity of a person. Runs inside the caller's transaction. */
public interface EraseUserIdentityUseCase {

    /** The User bound to the exact pair, whether the binding is active or not. */
    Optional<UUID> findUser(String issuer, String subject);

    /**
     * Holds the User and stops membership changes until the transaction ends.
     *
     * @return whether the User exists
     */
    boolean lockUser(UUID userId);

    /** Whether any membership of the User has not ended. */
    boolean hasMembershipNotEnded(UUID userId);

    /** Replaces the pair of every binding, cancels pending link proofs and records the evidence once. */
    Erasure erase(UUID userId);

    /**
     * @param erasedAt   when the evidence was first recorded
     * @param identities bindings replaced by this run
     * @param proofs     pending link proofs cancelled by this run
     */
    record Erasure(Instant erasedAt, int identities, int proofs) {
    }
}
