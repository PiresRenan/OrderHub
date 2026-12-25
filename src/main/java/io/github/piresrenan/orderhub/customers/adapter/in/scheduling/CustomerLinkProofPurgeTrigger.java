package io.github.piresrenan.orderhub.customers.adapter.in.scheduling;

import java.util.Objects;

import org.springframework.scheduling.annotation.Scheduled;

import io.micrometer.core.instrument.MeterRegistry;
import io.github.piresrenan.orderhub.customers.application.port.in.PurgeExpiredCustomerLinkProofsUseCase;
import io.github.piresrenan.orderhub.telemetry.OperationalEvent;

/** Runs the purge of Customer account link proofs every hour and counts its runs and rows. */
public final class CustomerLinkProofPurgeTrigger {

    private static final String RUNS = "orderhub.customers.proof.purge";
    private static final String ROWS = "orderhub.customers.proof.purge.rows";

    private final PurgeExpiredCustomerLinkProofsUseCase purge;
    private final MeterRegistry meters;

    /** Takes the bounded operation and the registry that receives the closed outcome vocabulary. */
    public CustomerLinkProofPurgeTrigger(PurgeExpiredCustomerLinkProofsUseCase purge, MeterRegistry meters) {
        this.purge = Objects.requireNonNull(purge, "purge");
        this.meters = Objects.requireNonNull(meters, "meters");
    }

    /** Runs one pass without hiding failures. */
    @Scheduled(fixedDelayString = "${orderhub.customers.proof-purge.fixed-delay:1h}")
    public void runOnePass() {
        try {
            meters.counter(ROWS).increment(purge.purgeOnePass());
            meters.counter(RUNS, "outcome", "success").increment();
        } catch (RuntimeException failure) {
            meters.counter(RUNS, "outcome", "failure").increment();
            OperationalEvent.CLEANUP_FAILED.record(failure);
            throw failure;
        }
    }
}
