package io.github.piresrenan.orderhub.authorization.application.port.in.bootstrap;

import java.util.UUID;

/**
 * Establishes the minimum Platform authority of the retained first operator.
 *
 * <p>Both operations require the caller's ambient transaction and never commit
 * independently. The grant vocabulary is fixed to
 * the Platform permissions of ADR-0031; this is not a generic root-grant port.</p>
 */
public interface FirstOperatorPlatformAuthorityUseCase {

    /**
     * Reports whether any Platform-scope administrative grant already exists.
     *
     * @return true when some User already holds Platform authority
     */
    boolean platformAuthorityExists();

    /**
     * Grants the five Platform permissions at Platform scope to one User that
     * must not already hold any of them.
     *
     * @param userId internal User established by the ceremony
     * @throws IllegalStateException when a grant was not newly applied
     */
    void establishFirstOperatorAuthority(UUID userId);
}
