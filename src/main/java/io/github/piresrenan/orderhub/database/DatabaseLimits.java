package io.github.piresrenan.orderhub.database;

import java.time.Duration;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

/**
 * Validated bounds of the application's database sessions.
 *
 * <p>The three time limits must grow in this order: a lock wait is shorter than a statement, and a statement is
 * shorter than a session left idle inside a transaction. Otherwise the shorter limit could never be the one that
 * fires.</p>
 *
 * @param poolSize                 connections of the application pool, from 2 to 50
 * @param lockTimeout              longest wait for a lock
 * @param statementTimeout         longest run of one statement
 * @param idleInTransactionTimeout longest time a session stays idle inside a transaction
 */
record DatabaseLimits(int poolSize, Duration lockTimeout, Duration statementTimeout,
        Duration idleInTransactionTimeout) {

    static final String PREFIX = "orderhub.database";
    static final int MIN_POOL_SIZE = 2;
    static final int MAX_POOL_SIZE = 50;

    DatabaseLimits {
        if (poolSize < MIN_POOL_SIZE || poolSize > MAX_POOL_SIZE) {
            throw new IllegalArgumentException(PREFIX + ".pool-size must be from " + MIN_POOL_SIZE + " to "
                    + MAX_POOL_SIZE);
        }
        requirePositive("lock-timeout", lockTimeout);
        requirePositive("statement-timeout", statementTimeout);
        requirePositive("idle-in-transaction-timeout", idleInTransactionTimeout);
        if (lockTimeout.compareTo(statementTimeout) >= 0) {
            throw new IllegalArgumentException(PREFIX + ".lock-timeout must be shorter than " + PREFIX
                    + ".statement-timeout");
        }
        if (statementTimeout.compareTo(idleInTransactionTimeout) >= 0) {
            throw new IllegalArgumentException(PREFIX + ".statement-timeout must be shorter than " + PREFIX
                    + ".idle-in-transaction-timeout");
        }
    }

    static DatabaseLimits from(Environment environment) {
        var binder = Binder.get(environment);
        return new DatabaseLimits(
                binder.bind(PREFIX + ".pool-size", Integer.class).orElse(10),
                binder.bind(PREFIX + ".lock-timeout", Duration.class).orElse(Duration.ofSeconds(3)),
                binder.bind(PREFIX + ".statement-timeout", Duration.class).orElse(Duration.ofSeconds(10)),
                binder.bind(PREFIX + ".idle-in-transaction-timeout", Duration.class)
                        .orElse(Duration.ofSeconds(15)));
    }

    /** Session options for the PostgreSQL {@code options} connection property. */
    String sessionOptions() {
        return "-c lock_timeout=" + lockTimeout.toMillis()
                + " -c statement_timeout=" + statementTimeout.toMillis()
                + " -c idle_in_transaction_session_timeout=" + idleInTransactionTimeout.toMillis();
    }

    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(PREFIX + "." + name + " must be a positive duration");
        }
    }
}
