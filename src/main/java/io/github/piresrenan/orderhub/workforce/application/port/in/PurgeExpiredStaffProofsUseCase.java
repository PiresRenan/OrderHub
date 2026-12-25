package io.github.piresrenan.orderhub.workforce.application.port.in;

/** Removes one bounded pass of Staff provisioning proofs whose term has ended (ADR-0033). */
public interface PurgeExpiredStaffProofsUseCase {

    /**
     * Removes expired proofs, at most the limit of one pass.
     *
     * @return the number of rows removed
     */
    int purgeOnePass();
}
