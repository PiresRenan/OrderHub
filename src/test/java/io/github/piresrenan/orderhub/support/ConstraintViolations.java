package io.github.piresrenan.orderhub.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.postgresql.util.PSQLException;

/**
 * Asserts that a statement is refused by a named database constraint (#71).
 *
 * <p>A test that only expects a generic data-integrity exception passes when the statement fails for any other
 * reason, such as a different constraint or a missing column. This helper reads the SQLSTATE and the constraint
 * name from the server error, so the test fails unless the constraint named in its title is the one that
 * refused the statement. A not-null violation is named {@code table.column}.</p>
 */
public final class ConstraintViolations {

    private static final String INTEGRITY_CLASS = "23";
    private static final String NOT_NULL = "23502";

    private ConstraintViolations() {
    }

    /**
     * Runs the action and requires an integrity-constraint violation of the named constraint.
     *
     * @param constraint name of the constraint, index or trigger-declared constraint that must refuse the action
     * @param action     the statement expected to be refused
     */
    public static void assertViolates(String constraint, ThrowingCallable action) {
        var thrown = catchThrowable(action);
        assertThat(thrown).as("the statement must be refused by constraint %s", constraint).isNotNull();
        var server = serverError(thrown);
        assertThat((Object) server).as("a database error must be the cause of %s", thrown).isNotNull();
        assertThat(server.getSQLState()).as("SQLSTATE of the refusal").startsWith(INTEGRITY_CLASS);
        assertThat(refusedBy(server)).as("constraint that refused the statement").isEqualTo(constraint);
    }

    /** A not-null violation names no constraint on the server, so it is identified as {@code table.column}. */
    private static String refusedBy(PSQLException server) {
        var message = server.getServerErrorMessage();
        return NOT_NULL.equals(server.getSQLState()) ? message.getTable() + "." + message.getColumn() : message.getConstraint();
    }

    private static PSQLException serverError(Throwable thrown) {
        for (var cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException server && server.getServerErrorMessage() != null) {
                return server;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return null;
    }
}
