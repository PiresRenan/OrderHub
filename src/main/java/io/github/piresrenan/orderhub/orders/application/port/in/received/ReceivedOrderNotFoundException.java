package io.github.piresrenan.orderhub.orders.application.port.in.received;

import io.github.piresrenan.orderhub.database.AnsweredFailure;

/** The Tenant has no such Order. */
public final class ReceivedOrderNotFoundException
        extends RuntimeException
        implements AnsweredFailure {

    private static final long serialVersionUID = 1L;

    public ReceivedOrderNotFoundException() {
        super("The Tenant has no such Order");
    }
}
