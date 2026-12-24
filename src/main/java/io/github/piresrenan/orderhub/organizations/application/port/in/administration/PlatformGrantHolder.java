package io.github.piresrenan.orderhub.organizations.application.port.in.administration;

import java.util.List;
import java.util.UUID;

/**
 * One User holding Platform grants.
 *
 * @param userId the holder
 * @param permissionCodes the Platform permission codes held, sorted
 */
public record PlatformGrantHolder(UUID userId, List<String> permissionCodes) {
    public PlatformGrantHolder {
        permissionCodes = List.copyOf(permissionCodes);
    }
}
