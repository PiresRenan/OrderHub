package io.github.piresrenan.orderhub.orders.application.port.in.received;

/** The actor may not view the Orders of the Tenant. */
public final class ReceivedOrdersDeniedException
        extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ReceivedOrdersDeniedException() {
        super("The actor may not view the Orders of the Tenant");
    }
}
