package io.github.piresrenan.orderhub.customers.application.port.in.directory;

import io.github.piresrenan.orderhub.database.AnsweredFailure;

/** Another Customer of the Tenant has the reference. */
public final class CustomerReferenceInUseException extends RuntimeException implements AnsweredFailure {

    private static final long serialVersionUID = 1L;

    /** Carries no identifier and no reference. */
    public CustomerReferenceInUseException() {
        super("Customer reference in use");
    }
}
