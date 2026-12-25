package io.github.piresrenan.orderhub.users.application.port.out;

/** Deletes identity link proofs that are past their term. */
public interface ExpiredIdentityLinkProofRepository {

    /**
     * Deletes one batch in its own transaction, skipping rows that someone else holds.
     *
     * @param limit largest number of rows removed
     * @return the number of rows removed
     */
    int deleteBatch(int limit);
}
