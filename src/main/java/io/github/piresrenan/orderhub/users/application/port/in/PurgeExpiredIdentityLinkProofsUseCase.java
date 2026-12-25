package io.github.piresrenan.orderhub.users.application.port.in;

/** Removes one bounded pass of identity link proofs whose term has ended (ADR-0033). */
public interface PurgeExpiredIdentityLinkProofsUseCase {

    /**
     * Removes expired proofs, at most the limit of one pass.
     *
     * @return the number of rows removed
     */
    int purgeOnePass();
}
