package io.github.piresrenan.orderhub.orders.application.port.in.received;

import io.github.piresrenan.orderhub.database.AnsweredFailure;

/** The actor may not view the Orders of the Tenant. */
public final class ReceivedOrdersDeniedException
        extends RuntimeException
        implements AnsweredFailure {

    private static final long serialVersionUID = 1L;

    public ReceivedOrdersDeniedException() {
        super("The actor may not view the Orders of the Tenant");
    }
}
