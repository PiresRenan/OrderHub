package io.github.piresrenan.orderhub.workforce.application.port.out;

/** Deletes Staff provisioning proofs that are past their term. */
public interface ExpiredStaffProofRepository {

    /**
     * Deletes one batch in its own transaction, skipping rows that someone else holds.
     *
     * @param limit largest number of rows removed
     * @return the number of rows removed
     */
    int deleteBatch(int limit);
}
