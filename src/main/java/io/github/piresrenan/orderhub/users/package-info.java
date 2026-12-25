/**
 * Owns Users and their external identity bindings.
 *
 * <p>Other modules reach it only through its published contracts. Allowed dependency: telemetry, only to record the
 * closed operational event of a failed proof purge.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = "telemetry")
package io.github.piresrenan.orderhub.users;
