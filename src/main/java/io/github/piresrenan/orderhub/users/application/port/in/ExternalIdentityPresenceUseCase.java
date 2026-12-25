package io.github.piresrenan.orderhub.users.application.port.in;

import java.util.UUID;

/**
 * Whether a User can sign in. Unlinking refuses the last such identity, so a true answer stays true until an issuer
 * leaves the server configuration.
 */
public interface ExternalIdentityPresenceUseCase {

    /**
     * Reads whether the User has at least one active external identity at an issuer the server still trusts.
     *
     * @param userId internal User identifier
     * @return false also when the User does not exist
     */
    boolean canSignIn(UUID userId);
}
