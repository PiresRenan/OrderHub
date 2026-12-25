package io.github.piresrenan.orderhub.authorization.application.port.out;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;

/**
 * Locks the Platform grant rows a change of authority is decided on, always in (user, permission) order so two
 * changes cannot deadlock. Both operations require the caller's transaction and hold the rows until it ends.
 */
public interface PlatformGrantLockRepository {

    /**
     * Locks and reads the actor's grants of PLATFORM_GRANTS_MANAGE and of one permission.
     *
     * @param actorUserId the actor
     * @param permission the permission about to be granted
     * @return which of the two the actor holds
     */
    Set<PermissionCode> lockActorGrants(UUID actorUserId, PermissionCode permission);

    /**
     * Locks and reads every grant of one permission and the actor's grant of PLATFORM_GRANTS_MANAGE.
     *
     * @param actorUserId the actor
     * @param permission the permission about to be revoked
     * @return the locked rows
     */
    List<HeldGrant> lockForRevocation(UUID actorUserId, PermissionCode permission);

    /**
     * One locked grant.
     *
     * @param userId the holder
     * @param permission the permission held
     */
    record HeldGrant(UUID userId, PermissionCode permission) {
    }
}
