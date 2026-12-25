package io.github.piresrenan.orderhub.customers.application.port.in.directory;

import io.github.piresrenan.orderhub.database.AnsweredFailure;

/** The Tenant has no such Customer; only a permission holder learns it. */
public final class CustomerNotFoundException extends RuntimeException implements AnsweredFailure {

    private static final long serialVersionUID = 1L;

    /** Carries no identifier and no reference. */
    public CustomerNotFoundException() {
        super("Customer not found");
    }
}
