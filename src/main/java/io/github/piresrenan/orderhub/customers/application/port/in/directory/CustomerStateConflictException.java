package io.github.piresrenan.orderhub.customers.application.port.in.directory;

import io.github.piresrenan.orderhub.database.AnsweredFailure;

/** The Customer exists with another reference. */
public final class CustomerStateConflictException extends RuntimeException implements AnsweredFailure {

    private static final long serialVersionUID = 1L;

    /** Carries no identifier and no reference. */
    public CustomerStateConflictException() {
        super("Customer state conflicts");
    }
}
