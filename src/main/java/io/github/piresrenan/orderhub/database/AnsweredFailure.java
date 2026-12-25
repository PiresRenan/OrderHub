package io.github.piresrenan.orderhub.database;

/**
 * Marks an exception that already has its own response, so {@link TransientFailures} never reads the database
 * failure it may carry as a cause.
 */
public interface AnsweredFailure {
}
