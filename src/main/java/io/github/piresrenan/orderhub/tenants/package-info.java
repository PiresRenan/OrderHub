/**
 * Owns Tenant lifecycle and the operational Tenant contracts.
 *
 * <p>Allowed dependencies: authorization::policy-model, because Tenant operations are decided with the shared
 * authorization vocabulary; authorization::administration, to authorize administrative Tenant actions.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {"authorization::policy-model", "authorization::administration"})
package io.github.piresrenan.orderhub.tenants;
