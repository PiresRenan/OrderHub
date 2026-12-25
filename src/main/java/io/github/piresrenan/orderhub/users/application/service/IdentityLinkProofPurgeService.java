package io.github.piresrenan.orderhub.users.application.service;

import java.util.Objects;

import io.github.piresrenan.orderhub.users.application.port.in.PurgeExpiredIdentityLinkProofsUseCase;
import io.github.piresrenan.orderhub.users.application.port.out.ExpiredIdentityLinkProofRepository;

/** One pass of the purge of identity link proofs: batches until one is not full, up to the limit of the pass (ADR-0033). */
public final class IdentityLinkProofPurgeService implements PurgeExpiredIdentityLinkProofsUseCase {

    private final ExpiredIdentityLinkProofRepository proofs;
    private final int batchSize;
    private final int batchesPerPass;

    /** Takes the owner persistence and the bounds of one pass. */
    public IdentityLinkProofPurgeService(ExpiredIdentityLinkProofRepository proofs, int batchSize, int batchesPerPass) {
        this.proofs = Objects.requireNonNull(proofs, "proofs");
        if (batchSize < 1 || batchesPerPass < 1) {
            throw new IllegalArgumentException("The purge bounds must be positive");
        }
        this.batchSize = batchSize;
        this.batchesPerPass = batchesPerPass;
    }

    @Override
    public int purgeOnePass() {
        int removed = 0;
        for (int batch = 0; batch < batchesPerPass; batch++) {
            var deleted = proofs.deleteBatch(batchSize);
            removed += deleted;
            if (deleted < batchSize) {
                break;
            }
        }
        return removed;
    }
}
