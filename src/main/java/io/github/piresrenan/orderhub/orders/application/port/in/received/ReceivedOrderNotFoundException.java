package io.github.piresrenan.orderhub.orders.application.port.in.received;

/** The Tenant has no such Order. */
public final class ReceivedOrderNotFoundException
        extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ReceivedOrderNotFoundException() {
        super("The Tenant has no such Order");
    }
}
