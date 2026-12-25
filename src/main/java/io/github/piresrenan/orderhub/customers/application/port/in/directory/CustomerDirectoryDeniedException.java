package io.github.piresrenan.orderhub.customers.application.port.in.directory;

import io.github.piresrenan.orderhub.database.AnsweredFailure;

/** The actor may not use the Customers of this Tenant; the reason is never told apart. */
public final class CustomerDirectoryDeniedException extends RuntimeException implements AnsweredFailure {

    private static final long serialVersionUID = 1L;

    /** Carries no identifier and no reference. */
    public CustomerDirectoryDeniedException() {
        super("Customer operation denied");
    }
}
