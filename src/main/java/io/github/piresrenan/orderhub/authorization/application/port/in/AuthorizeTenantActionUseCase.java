package io.github.piresrenan.orderhub.authorization.application.port.in;

import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionEnvelope;
import io.github.piresrenan.orderhub.authorization.domain.model.TenantAuthorizationRequest;

/**
 * Framework-neutral boundary for one Tenant-scoped authorization decision.
 */
public interface AuthorizeTenantActionUseCase {

    /**
     * Decides one request against the supplied actor envelope.
     *
     * @param request       the Tenant-scoped request
     * @param actorEnvelope the already resolved ceiling of the actor
     * @return the decision; only {@code ALLOW} lets the caller proceed
     * @throws io.github.piresrenan.orderhub.authorization.application.port.in.current.TenantAuthorizationUnavailableException
     *         when the authority cannot be read, so that no decision exists
     */
    AuthorizationDecision authorize(
            TenantAuthorizationRequest request,
            PermissionEnvelope actorEnvelope);
}
