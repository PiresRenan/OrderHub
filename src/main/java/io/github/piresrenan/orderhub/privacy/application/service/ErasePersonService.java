package io.github.piresrenan.orderhub.privacy.application.service;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import io.github.piresrenan.orderhub.analytics.application.port.in.erasure.EraseAnalyticalPseudonymsUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.in.erasure.HoldsAdministrativeGrantUseCase;
import io.github.piresrenan.orderhub.privacy.application.port.in.ErasePersonUseCase;
import io.github.piresrenan.orderhub.privacy.application.port.out.ErasureTransaction;
import io.github.piresrenan.orderhub.users.application.port.in.erasure.EraseUserIdentityUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.erasure.EraseStaffPersonDataUseCase;

/** Refuses while the person still has authority, then removes what identifies the person, all or nothing. */
public final class ErasePersonService implements ErasePersonUseCase {

    private final EraseUserIdentityUseCase identities;
    private final HoldsAdministrativeGrantUseCase grants;
    private final EraseStaffPersonDataUseCase staff;
    private final EraseAnalyticalPseudonymsUseCase pseudonyms;
    private final ErasureTransaction transaction;

    /** Takes one port of each owner and the transaction around them. */
    public ErasePersonService(EraseUserIdentityUseCase identities, HoldsAdministrativeGrantUseCase grants,
            EraseStaffPersonDataUseCase staff, EraseAnalyticalPseudonymsUseCase pseudonyms,
            ErasureTransaction transaction) {
        this.identities = Objects.requireNonNull(identities, "identities");
        this.grants = Objects.requireNonNull(grants, "grants");
        this.staff = Objects.requireNonNull(staff, "staff");
        this.pseudonyms = Objects.requireNonNull(pseudonyms, "pseudonyms");
        this.transaction = Objects.requireNonNull(transaction, "transaction");
    }

    @Override
    public Result eraseUser(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return run(() -> Optional.of(userId));
    }

    @Override
    public Result eraseIdentity(String issuer, String subject) {
        Objects.requireNonNull(issuer, "issuer");
        Objects.requireNonNull(subject, "subject");
        return run(() -> identities.findUser(issuer, subject));
    }

    private Result run(Supplier<Optional<UUID>> person) {
        return transaction.execute(() -> {
            var found = person.get();
            if (found.isEmpty() || !identities.lockUser(found.get())) {
                return new Result(Outcome.UNKNOWN_PERSON, null);
            }
            var userId = found.get();
            if (identities.hasMembershipNotEnded(userId)) {
                return new Result(Outcome.MEMBERSHIP_NOT_ENDED, null);
            }
            if (grants.holdsAnyGrant(userId)) {
                return new Result(Outcome.ADMINISTRATIVE_GRANT, null);
            }
            var erasure = identities.erase(userId);
            var removed = pseudonyms.erasePseudonyms(staff.staffIdsOf(userId));
            var labels = staff.eraseLabels(userId);
            return new Result(Outcome.ERASED, new Receipt(userId, erasure.erasedAt(), erasure.identities(), removed,
                    erasure.proofs(), labels));
        });
    }
}
