package io.github.piresrenan.orderhub.workforce.application.port.in;

/** Removes the personal label from expired invitations and from terminated members (ADR-0027). */
@FunctionalInterface
public interface PurgeExpiredStaffLabelsUseCase {

    /** Erases one bounded run and returns how many invitations and profiles changed. */
    int purgeOneBatch();
}
