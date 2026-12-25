package io.github.piresrenan.orderhub.users.application.service;

import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.users.application.port.in.ExternalIdentityPresenceUseCase;
import io.github.piresrenan.orderhub.users.application.port.out.ExternalIdentityLifecycleRepository;
import io.github.piresrenan.orderhub.users.application.port.out.TrustedExternalIdentityProviders;

/** Answers from the User's own bindings and the configured issuers. */
public final class ExternalIdentityPresenceService implements ExternalIdentityPresenceUseCase {

    private final ExternalIdentityLifecycleRepository identities;
    private final TrustedExternalIdentityProviders providers;

    /** Reads through the lifecycle repository and asks the configured trust, as unlinking does. */
    public ExternalIdentityPresenceService(ExternalIdentityLifecycleRepository identities,
            TrustedExternalIdentityProviders providers) {
        this.identities = Objects.requireNonNull(identities, "identities");
        this.providers = Objects.requireNonNull(providers, "providers");
    }

    @Override
    public boolean canSignIn(UUID userId) {
        return identities.accounts(Objects.requireNonNull(userId, "userId")).stream()
                .anyMatch(account -> account.active() && providers.isTrusted(account.issuer()));
    }
}
