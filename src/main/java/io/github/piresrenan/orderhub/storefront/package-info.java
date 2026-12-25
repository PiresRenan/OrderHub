/**
 * What a Customer may see before ordering (ADR-0032). It only reads and owns no data.
 *
 * <p>Allowed edges and why:</p>
 * <ul>
 *   <li>{@code catalog::api}: the ACTIVE Variants and their base prices;</li>
 *   <li>{@code inventory::api}: whether one unit would be accepted now;</li>
 *   <li>{@code customers::account-binding}: the accounts of the caller and the exact account link;</li>
 *   <li>{@code authorization::*}: the Customer permission and resource ownership decision;</li>
 *   <li>{@code security::api}: the trusted actor and Tenant of the request.</li>
 * </ul>
 *
 * <p>None of those modules depends on this one.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {
        "catalog::api", "inventory::api", "customers::account-binding", "security::api",
        "authorization::policy-model", "authorization::tenant-authorization",
        "authorization::customer-owned-resource"})
package io.github.piresrenan.orderhub.storefront;
