package io.github.piresrenan.orderhub.orders.application.port.in;

import io.github.piresrenan.orderhub.database.AnsweredFailure;
import java.util.Objects;

/**
 * A priced create-Order request that cannot be accepted. It carries no price or identifier.
 */
public final class OrderPriceRejectedException
        extends RuntimeException
        implements AnsweredFailure {

    private static final long serialVersionUID = 1L;

    /** Why the price was refused. */
    public enum Reason {
        PRICE_UNAVAILABLE,
        ORDER_TOTAL_TOO_LARGE,
        ORDER_TOTAL_CHANGED
    }

    private final Reason reason;

    public OrderPriceRejectedException(
            Reason reason) {

        super("Order price rejected");
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public Reason reason() {
        return reason;
    }
}
