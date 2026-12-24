/**
 * Thin HTTP adaptation for platform and organization administration.
 *
 * <p>orders::received lets the Tenant administration paths show the Orders a Tenant received.</p>
 */
@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "organizations::administration",
                "tenants::administration",
                "security::api",
                "users::api",
                "workforce::staff-provisioning",
                "workforce::membership-administration",
                "customers::account-linking",
                "authorization::staff-provisioning",
                "orders::received"
        })
package io.github.piresrenan.orderhub.administration;
