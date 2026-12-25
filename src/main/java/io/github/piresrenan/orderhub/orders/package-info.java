/**
 * Owns Orders and their creation, idempotency and lifecycle.
 *
 * <p>Allowed dependencies: authorization::policy-model and authorization::tenant-authorization, to authorize
 * Order actions; authorization::customer-owned-resource, to authorize actions on a Customer's own Orders;
 * catalog::api and inventory::api, to check orderability and reserve stock; security::api, for the
 * authenticated principal; customers::account-binding, to find the Customer of the caller;
 * tenants::operational, to scope Orders to a Tenant; database, to classify transient database failures for the
 * failure metric and to mark the exceptions that have their own answer;
 * workforce::staff-authorization and users::api, to check that a Staff member may view the Orders the
 * Tenant received.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {
        "authorization::policy-model", "authorization::tenant-authorization",
        "authorization::customer-owned-resource", "catalog::api", "inventory::api",
        "security::api", "customers::account-binding", "tenants::operational", "database",
        "workforce::staff-authorization", "users::api"})
package io.github.piresrenan.orderhub.orders;
