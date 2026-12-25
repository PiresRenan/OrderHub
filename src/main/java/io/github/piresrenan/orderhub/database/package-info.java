/**
 * Owns the bounds of the database connections: the pool size, the session time limits and the connection that
 * answers readiness.
 *
 * <p>Allowed dependencies: telemetry, to log a transient failure that it answers. The {@code migrate} command does not load it, so the migration
 * connection never carries the session limits of the application.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = "telemetry")
package io.github.piresrenan.orderhub.database;
