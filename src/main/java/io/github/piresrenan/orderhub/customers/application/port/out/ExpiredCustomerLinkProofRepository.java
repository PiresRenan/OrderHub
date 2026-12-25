package io.github.piresrenan.orderhub.customers.application.port.out;

/** Deletes Customer account link proofs that are past their term. */
public interface ExpiredCustomerLinkProofRepository {

    /**
     * Deletes one batch in its own transaction, skipping rows that someone else holds.
     *
     * @param limit largest number of rows removed
     * @return the number of rows removed
     */
    int deleteBatch(int limit);
}
