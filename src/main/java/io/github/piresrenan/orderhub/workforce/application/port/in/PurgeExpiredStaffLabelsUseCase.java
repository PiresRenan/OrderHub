package io.github.piresrenan.orderhub.workforce.application.port.in;

/** Removes the personal label from invitations that can no longer be accepted (ADR-0027). */
@FunctionalInterface
public interface PurgeExpiredStaffLabelsUseCase {

    /** Erases one bounded batch and returns how many intents changed. */
    int purgeOneBatch();
}
