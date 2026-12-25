/**
 * Owns Customers and the binding between a Customer account and a User.
 *
 * <p>Allowed dependencies: authorization::policy-model, for the shared authorization vocabulary;
 * tenants::operational, to scope Customers to a Tenant; users::api, to identify the User of a binding;
 * workforce::staff-authorization, to authorize staff operations; database, to mark the refusals that have their
 * own answer; telemetry, only to record
 * the closed operational event of a failed proof purge.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {
        "authorization::policy-model", "tenants::operational", "users::api", "workforce::staff-authorization", "database", "telemetry"})
package io.github.piresrenan.orderhub.customers;
