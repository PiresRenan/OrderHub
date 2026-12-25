package io.github.piresrenan.orderhub.workforce.adapter.in.scheduling;

import java.util.Objects;

import org.springframework.scheduling.annotation.Scheduled;

import io.github.piresrenan.orderhub.telemetry.OperationalEvent;
import io.github.piresrenan.orderhub.workforce.application.port.in.PurgeExpiredStaffLabelsUseCase;

import io.micrometer.core.instrument.MeterRegistry;

/** Runs the label purge of ADR-0027 every hour and counts its outcome. */
public final class StaffLabelPurgeTrigger {

    private static final String METRIC = "orderhub.workforce.staff.label.purge";

    private final PurgeExpiredStaffLabelsUseCase purge;
    private final MeterRegistry meters;

    /** Takes the bounded operation and the registry that receives the closed outcome vocabulary. */
    public StaffLabelPurgeTrigger(PurgeExpiredStaffLabelsUseCase purge, MeterRegistry meters) {
        this.purge = Objects.requireNonNull(purge, "purge");
        this.meters = Objects.requireNonNull(meters, "meters");
    }

    /** Runs one batch without hiding failures. */
    @Scheduled(fixedDelayString = "${orderhub.workforce.staff-label-purge.fixed-delay:1h}")
    public void runOneBatch() {
        try {
            purge.purgeOneBatch();
            meters.counter(METRIC, "outcome", "success").increment();
        } catch (RuntimeException failure) {
            meters.counter(METRIC, "outcome", "failure").increment();
            OperationalEvent.CLEANUP_FAILED.record(failure);
            throw failure;
        }
    }
}
