package io.github.piresrenan.orderhub.orders.adapter.out.observability.micrometer;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.function.Predicate;


import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.CatalogOrderabilityRejectedException;
import io.github.piresrenan.orderhub.database.TransientFailures;
import io.github.piresrenan.orderhub.inventory.application.port.in.InventoryCommitmentRejectedException;
import io.github.piresrenan.orderhub.orders.application.idempotency.CreateOrderIdempotencyKeyReusedException;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateOrderAllocationOutcome;
import io.github.piresrenan.orderhub.orders.application.port.in.OrderPriceRejectedException;
import io.github.piresrenan.orderhub.orders.application.port.out.CreateOrderIdempotencyInProgressException;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateOrderCommand;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateOrderExecutionKind;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateOrderResult;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateOrderUseCase;

/**
 * Micrometer decorator for create-Order operational outcomes.
 *
 * <p>
 * Metric dimensions are deliberately bounded. Business identifiers such as
 * tenant, Order, Variant, Product, SKU and Customer never become meter tags.
 * Individual diagnostics continue through request/correlation tracing.
 * </p>
 */
public final class MicrometerObservedCreateOrderUseCase
        implements CreateOrderUseCase {

    private static final String ALLOCATION_METRIC =
            "orderhub.orders.create.allocation";

    private static final String FAILURE_METRIC =
            "orderhub.orders.create.failure";

    private static final String OUTCOME_TAG =
            "outcome";

    private static final String REASON_TAG =
            "reason";

    private final CreateOrderUseCase delegate;
    private final MeterRegistry meterRegistry;

    public MicrometerObservedCreateOrderUseCase(
            CreateOrderUseCase delegate,
            MeterRegistry meterRegistry) {

        this.delegate =
                Objects.requireNonNull(
                        delegate,
                        "delegate");

        this.meterRegistry =
                Objects.requireNonNull(
                        meterRegistry,
                        "meterRegistry");
    }

    @Override
    public CreateOrderResult create(
            CreateOrderCommand command) {

        try {
            var result =
                    delegate.create(
                            command);

            if (result.executionKind()
                    == CreateOrderExecutionKind.FIRST_EXECUTION) {

                recordAllocationOutcome(
                        result.allocationOutcome());
            }

            return result;

        } catch (CreateOrderIdempotencyKeyReusedException
                | CreateOrderIdempotencyInProgressException expectedConflict) {

            /*
             * These are expected durable-idempotency protocol outcomes.
             *
             * Their dedicated idempotency metrics already describe the event.
             * Recording them again as generic create failures would contaminate
             * technical alerting and double-count retry/control traffic.
             */
            throw expectedConflict;

        } catch (RuntimeException failure) {

            recordFailure(
                    classifyFailure(
                            failure));

            throw failure;
        }
    }

    private void recordAllocationOutcome(
            CreateOrderAllocationOutcome outcome) {

        Counter.builder(
                        ALLOCATION_METRIC)
                .description(
                        "Successful new Order creation by Inventory allocation outcome")
                .tag(
                        OUTCOME_TAG,
                        allocationOutcomeTag(
                                outcome))
                .register(
                        meterRegistry)
                .increment();
    }

    private void recordFailure(
            String reason) {

        Counter.builder(
                        FAILURE_METRIC)
                .description(
                        "Failed Order creation by bounded operational reason")
                .tag(
                        REASON_TAG,
                        reason)
                .register(
                        meterRegistry)
                .increment();
    }

    private static String allocationOutcomeTag(
            CreateOrderAllocationOutcome outcome) {

        Objects.requireNonNull(
                outcome,
                "outcome");

        return switch (outcome) {
            case FULLY_ALLOCATED ->
                    "fully_allocated";
            case PARTIALLY_BACKORDERED ->
                    "partially_backordered";
            case FULLY_BACKORDERED ->
                    "fully_backordered";
        };
    }

    private static String classifyFailure(
            RuntimeException failure) {

        if (containsCause(
                failure,
                CatalogOrderabilityRejectedException.class::isInstance)) {

            return "catalog_item_unavailable";
        }
        if (containsCause(
                failure,
                InventoryCommitmentRejectedException.class::isInstance)) {

            return "insufficient_inventory";
        }
        if (containsCause(
                failure,
                OrderPriceRejectedException.class::isInstance)) {

            return "price_rejected";
        }

        /*
         * One classifier serves the response and the metric. It reads the whole
         * chain of causes and gives the precise reason priority over the broad
         * transient category.
         */
        return switch (TransientFailures.classify(failure).reason()) {
            case LOCK_TIMEOUT ->
                    "lock_timeout";
            case DEADLOCK ->
                    "deadlock";
            case TRANSIENT_DATABASE ->
                    "transient_database";
            case NONE ->
                    "technical_failure";
        };
    }

    private static boolean containsCause(
            Throwable failure,
            Predicate<Throwable> predicate) {

        var seen =
                Collections.newSetFromMap(
                        new IdentityHashMap<Throwable, Boolean>());

        var current =
                failure;

        while (current != null
                && seen.add(current)) {

            if (predicate.test(current)) {
                return true;
            }

            current =
                    current.getCause();
        }

        return false;
    }
}
