package io.github.piresrenan.orderhub.users.application.service;

import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.users.application.port.in.ExternalIdentityPresenceUseCase;
import io.github.piresrenan.orderhub.users.application.port.out.ExternalIdentityLifecycleRepository;

/** Answers from the User's own bindings. */
public final class ExternalIdentityPresenceService implements ExternalIdentityPresenceUseCase {

    private final ExternalIdentityLifecycleRepository identities;

    /** Reads through the lifecycle repository. */
    public ExternalIdentityPresenceService(ExternalIdentityLifecycleRepository identities) {
        this.identities = Objects.requireNonNull(identities, "identities");
    }

    @Override
    public boolean hasActiveIdentity(UUID userId) {
        return identities.accounts(Objects.requireNonNull(userId, "userId")).stream()
                .anyMatch(ExternalIdentityLifecycleRepository.Account::active);
    }
}
