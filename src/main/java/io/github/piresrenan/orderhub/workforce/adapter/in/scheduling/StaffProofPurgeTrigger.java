package io.github.piresrenan.orderhub.workforce.adapter.in.scheduling;

import java.util.Objects;

import org.springframework.scheduling.annotation.Scheduled;

import io.micrometer.core.instrument.MeterRegistry;
import io.github.piresrenan.orderhub.workforce.application.port.in.PurgeExpiredStaffProofsUseCase;
import io.github.piresrenan.orderhub.telemetry.OperationalEvent;

/** Runs the purge of Staff provisioning proofs every hour and counts its runs and rows. */
public final class StaffProofPurgeTrigger {

    private static final String RUNS = "orderhub.workforce.proof.purge";
    private static final String ROWS = "orderhub.workforce.proof.purge.rows";

    private final PurgeExpiredStaffProofsUseCase purge;
    private final MeterRegistry meters;

    /** Takes the bounded operation and the registry that receives the closed outcome vocabulary. */
    public StaffProofPurgeTrigger(PurgeExpiredStaffProofsUseCase purge, MeterRegistry meters) {
        this.purge = Objects.requireNonNull(purge, "purge");
        this.meters = Objects.requireNonNull(meters, "meters");
    }

    /** Runs one pass without hiding failures. */
    @Scheduled(fixedDelayString = "${orderhub.workforce.proof-purge.fixed-delay:1h}")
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
