package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.UUID;

/**
 * Platform grant administration (ADR-0031). Every operation requires PLATFORM_GRANTS_MANAGE, evaluated before
 * any lookup of a target.
 */
public interface PlatformGrantsUseCase {

    /**
     * Lists the holders of Platform grants.
     *
     * @param actorUserId authenticated actor
     * @param afterUserId exclusive cursor, or null
     * @param limit page size
     * @return one page
     */
    PlatformGrantPage list(UUID actorUserId, UUID afterUserId, int limit);

    /**
     * Makes a User hold a Platform permission.
     *
     * @param actorUserId authenticated actor
     * @param targetUserId the User
     * @param permissionCode one of the Platform permission codes
     * @param correlationId correlation of the evidence
     */
    void grant(UUID actorUserId, UUID targetUserId, String permissionCode, UUID correlationId);

    /**
     * Makes a User not hold a Platform permission.
     *
     * @param actorUserId authenticated actor
     * @param targetUserId the User
     * @param permissionCode one of the Platform permission codes
     * @param correlationId correlation of the evidence
     */
    void revoke(UUID actorUserId, UUID targetUserId, String permissionCode, UUID correlationId);
}
