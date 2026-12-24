package io.github.piresrenan.orderhub.users.application.port.in;

import java.util.UUID;

/** Whether a User can sign in. Unlinking refuses the last active identity, so a true answer stays true. */
public interface ExternalIdentityPresenceUseCase {

    /**
     * Reads whether the User has at least one active external identity.
     *
     * @param userId internal User identifier
     * @return false also when the User does not exist
     */
    boolean hasActiveIdentity(UUID userId);
}
