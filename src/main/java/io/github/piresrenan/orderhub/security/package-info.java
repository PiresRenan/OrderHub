/**
 * Owns request authentication, token verification and the sanitized bearer responses.
 *
 * <p>Allowed dependencies: tenants::operational, to resolve the Tenant a request is for; users::api and
 * users::identity-provider-trust, to resolve the User behind a verified external identity and to know which
 * identity providers are trusted; telemetry, to log that identity verification is unavailable.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {
        "tenants::operational", "users::api", "users::identity-provider-trust", "telemetry"})
package io.github.piresrenan.orderhub.security;
