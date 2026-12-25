package io.github.piresrenan.orderhub.privacy.application.port.in;

import java.time.Instant;
import java.util.UUID;

/** Erases one person, or refuses without changing anything (ADR-0033). */
public interface ErasePersonUseCase {

    /** Erases the User with this identifier. */
    Result eraseUser(UUID userId);

    /** Erases the User bound to this exact pair. */
    Result eraseIdentity(String issuer, String subject);

    /** Closed outcomes of a request. */
    enum Outcome {
        ERASED,
        UNKNOWN_PERSON,
        MEMBERSHIP_NOT_ENDED,
        ADMINISTRATIVE_GRANT
    }

    /**
     * What happened; only internal identifiers, the date and counts.
     *
     * @param outcome what happened
     * @param receipt what was erased, or {@code null} when nothing was
     */
    record Result(Outcome outcome, Receipt receipt) {
    }

    /**
     * @param userId     the erased User
     * @param erasedAt   when the evidence was first recorded
     * @param identities bindings replaced by this run
     * @param pseudonyms analytical pseudonyms removed by this run
     * @param proofs     pending identity link proofs cancelled by this run
     * @param labels     Staff labels removed by this run
     */
    record Receipt(UUID userId, Instant erasedAt, int identities, int pseudonyms, int proofs, int labels) {
    }
}
