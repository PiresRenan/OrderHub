package io.github.piresrenan.orderhub.users.adapter.in.scheduling;

import java.util.Objects;

import org.springframework.scheduling.annotation.Scheduled;

import io.micrometer.core.instrument.MeterRegistry;
import io.github.piresrenan.orderhub.users.application.port.in.PurgeExpiredIdentityLinkProofsUseCase;
import io.github.piresrenan.orderhub.telemetry.OperationalEvent;

/** Runs the purge of identity link proofs every hour and counts its runs and rows. */
public final class IdentityLinkProofPurgeTrigger {

    private static final String RUNS = "orderhub.users.proof.purge";
    private static final String ROWS = "orderhub.users.proof.purge.rows";

    private final PurgeExpiredIdentityLinkProofsUseCase purge;
    private final MeterRegistry meters;

    /** Takes the bounded operation and the registry that receives the closed outcome vocabulary. */
    public IdentityLinkProofPurgeTrigger(PurgeExpiredIdentityLinkProofsUseCase purge, MeterRegistry meters) {
        this.purge = Objects.requireNonNull(purge, "purge");
        this.meters = Objects.requireNonNull(meters, "meters");
    }

    /** Runs one pass without hiding failures. */
    @Scheduled(fixedDelayString = "${orderhub.users.proof-purge.fixed-delay:1h}")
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
