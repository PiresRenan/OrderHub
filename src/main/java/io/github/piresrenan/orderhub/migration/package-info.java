/**
 * Owns the {@code migrate} command and the check that the schema is complete before the application starts.
 *
 * <p>Allowed dependency: security::transport, so that a migration checks the same transport profile as the
 * application before it opens a connection.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = "security::transport")
package io.github.piresrenan.orderhub.migration;
