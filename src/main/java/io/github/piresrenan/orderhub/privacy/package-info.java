/**
 * Composes the erasure of a person (ADR-0033) and its one-shot command. It owns no table.
 *
 * <p>Allowed dependencies: the erasure interface of each owner of what is erased or checked.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {
        "users::erasure", "authorization::erasure", "workforce::erasure", "analytics::erasure"})
package io.github.piresrenan.orderhub.privacy;
