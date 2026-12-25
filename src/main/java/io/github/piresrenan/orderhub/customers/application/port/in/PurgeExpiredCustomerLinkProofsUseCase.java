package io.github.piresrenan.orderhub.customers.application.port.in;

/** Removes one bounded pass of Customer account link proofs whose term has ended (ADR-0033). */
public interface PurgeExpiredCustomerLinkProofsUseCase {

    /**
     * Removes expired proofs, at most the limit of one pass.
     *
     * @return the number of rows removed
     */
    int purgeOnePass();
}
