package io.github.piresrenan.orderhub.organizations.application.service;

import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.authorization.application.port.in.administration.AdministrativeGrantReadUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.in.administration.AuthorizeAdministrativeActionUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.in.administration.PlatformGrantAdministrationUseCase;
import io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeGrant;
import io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeScope;
import io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeScopeType;
import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrationAccessDeniedException;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeConflictException;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.AdministrativeTargetNotFoundException;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformGrantHolder;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformGrantPage;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformGrantsUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.ExternalIdentityPresenceUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.UserExistenceUseCase;

/** Composes the Authorization rules with what only Users knows about the target. */
public final class PlatformGrantsService implements PlatformGrantsUseCase {

    private final AuthorizeAdministrativeActionUseCase authorization;
    private final AdministrativeGrantReadUseCase reads;
    private final PlatformGrantAdministrationUseCase grants;
    private final UserExistenceUseCase users;
    private final ExternalIdentityPresenceUseCase identities;

    /** Wires the composition. */
    public PlatformGrantsService(AuthorizeAdministrativeActionUseCase authorization,
            AdministrativeGrantReadUseCase reads, PlatformGrantAdministrationUseCase grants,
            UserExistenceUseCase users, ExternalIdentityPresenceUseCase identities) {
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.reads = Objects.requireNonNull(reads, "reads");
        this.grants = Objects.requireNonNull(grants, "grants");
        this.users = Objects.requireNonNull(users, "users");
        this.identities = Objects.requireNonNull(identities, "identities");
    }

    @Override
    public PlatformGrantPage list(UUID actorUserId, UUID afterUserId, int limit) {
        requireGrantsAuthority(actorUserId);
        var page = reads.platformGrantHolders(afterUserId, limit);
        return new PlatformGrantPage(
                page.holders().stream().map(holder -> new PlatformGrantHolder(holder.userId(), holder.permissionCodes()))
                        .toList(),
                page.nextAfterUserId());
    }

    @Override
    public void grant(UUID actorUserId, UUID targetUserId, String permissionCode, UUID correlationId) {
        requireGrantsAuthority(actorUserId);
        var permission = platformPermission(permissionCode);
        require(grants.grant(actorUserId, targetUserId, permission, correlationId,
                () -> identities.canSignIn(targetUserId)));
    }

    @Override
    public void revoke(UUID actorUserId, UUID targetUserId, String permissionCode, UUID correlationId) {
        requireGrantsAuthority(actorUserId);
        var permission = platformPermission(permissionCode);
        require(grants.revoke(actorUserId, targetUserId, permission, correlationId, () -> users.exists(targetUserId),
                identities::canSignIn));
    }

    private void requireGrantsAuthority(UUID actorUserId) {
        var required = new AdministrativeGrant(Objects.requireNonNull(actorUserId, "actorUserId"),
                AdministrativeScope.platform(), PermissionCode.PLATFORM_GRANTS_MANAGE);
        if (authorization.authorize(required) != AuthorizationDecision.ALLOW) {
            throw new AdministrationAccessDeniedException();
        }
    }

    /** The closed list of grantable permissions; the refusal never repeats the received value. */
    private static PermissionCode platformPermission(String raw) {
        for (var permission : PermissionCode.values()) {
            if (permission.name().equals(raw) && permission.supportsAdministrativeScope(AdministrativeScopeType.PLATFORM)) {
                return permission;
            }
        }
        throw new IllegalArgumentException("Invalid platform permission");
    }

    private static void require(PlatformGrantAdministrationUseCase.Outcome outcome) {
        switch (outcome) {
            case APPLIED, NO_CHANGE -> { }
            case DENIED -> throw new AdministrationAccessDeniedException();
            case TARGET_NOT_FOUND -> throw new AdministrativeTargetNotFoundException();
            case LAST_HOLDER -> throw new AdministrativeConflictException();
        }
    }
}
