/**
 * The dependency on telemetry is only to record the closed operational event of a failed label or proof purge.
 */
@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {"authorization :: policy-model", "authorization :: tenant-authorization",
                "authorization :: staff-provisioning", "users :: api", "tenants :: operational",
                "telemetry"}
)
package io.github.piresrenan.orderhub.workforce;
