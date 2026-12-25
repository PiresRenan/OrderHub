package io.github.piresrenan.orderhub.database;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransientConnectionException;
import java.sql.SQLTransientException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;

/**
 * The one classifier of database failures that a client can repeat. The response and the failure metric both use it.
 *
 * <p>It reads the whole chain of causes. A full pool, a transaction that could not begin, a serialization failure
 * (40001), a deadlock (40P01), a lock wait that ran out (55P03), a cancelled statement (57014), too many connections
 * (53300) and a transaction timeout all mean that nothing was written. A broken connection (class 08) or a server
 * shutdown (57P01 to 57P03) means that it is not known whether the transaction committed. The chain is not read
 * past an {@link AnsweredFailure}.</p>
 */
public final class TransientFailures {

    private static final Set<String> NOT_WRITTEN_STATES = Set.of("40001", "40P01", "55P03", "57014", "53300");
    private static final Set<String> UNKNOWN_STATES = Set.of("57P01", "57P02", "57P03");

    private TransientFailures() {
    }

    /** Whether the failure left a write behind. */
    public enum Outcome {
        /** The transaction did not commit; repeating is safe on every route. */
        NOT_WRITTEN,
        /** It is not known whether the transaction committed; only an idempotent route can be repeated. */
        UNKNOWN,
        /** Not a transient database failure. */
        OTHER
    }

    /** Bounded reason of the failure metric. */
    public enum Reason {
        /** A lock wait, a statement or a transaction ran out of time. */
        LOCK_TIMEOUT,
        /** The database chose this transaction to end a deadlock. */
        DEADLOCK,
        /** Another transient database failure. */
        TRANSIENT_DATABASE,
        /** Not a database failure that can be repeated. */
        NONE
    }

    /**
     * Result of {@link #classify(Throwable)}.
     *
     * @param outcome whether a write may have been left behind
     * @param reason  the bounded metric reason
     */
    public record Classification(Outcome outcome, Reason reason) {
    }

    /**
     * Classifies a failure by its chain of causes.
     *
     * @param failure the failure, possibly wrapped
     * @return the classification
     */
    public static Classification classify(Throwable failure) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        var notWritten = false;
        var unknown = false;
        var lock = false;
        var deadlock = false;
        var transientFailure = false;
        for (var current = failure; current != null && seen.add(current); current = current.getCause()) {
            if (current instanceof AnsweredFailure) {
                break;
            }
            var state = current instanceof SQLException sql ? sql.getSQLState() : null;
            notWritten |= current instanceof CannotCreateTransactionException
                    || current instanceof CannotGetJdbcConnectionException
                    || current instanceof SQLTransientConnectionException
                    || current instanceof TransactionTimedOutException
                    || state != null && NOT_WRITTEN_STATES.contains(state);
            unknown |= state != null && (state.startsWith("08") || UNKNOWN_STATES.contains(state));
            lock |= current instanceof TransactionTimedOutException || current instanceof SQLTimeoutException
                    || "57014".equals(state) || "55P03".equals(state);
            deadlock |= "40P01".equals(state);
            transientFailure |= current instanceof SQLTransientException
                    || current instanceof TransientDataAccessException
                    || state != null && (state.startsWith("08") || state.startsWith("40"));
        }
        var outcome = notWritten ? Outcome.NOT_WRITTEN : unknown ? Outcome.UNKNOWN : Outcome.OTHER;
        var reason = lock ? Reason.LOCK_TIMEOUT : deadlock ? Reason.DEADLOCK
                : transientFailure || outcome != Outcome.OTHER ? Reason.TRANSIENT_DATABASE : Reason.NONE;
        return new Classification(outcome, reason);
    }
}
