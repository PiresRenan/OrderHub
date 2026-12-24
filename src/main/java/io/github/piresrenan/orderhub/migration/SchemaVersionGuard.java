package io.github.piresrenan.orderhub.migration;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;

/**
 * Refuses to start an application whose database is not migrated (#68).
 *
 * <p>When the application does not migrate (the retained deployment and Compose), it reads the Flyway history and
 * requires every migration it knows to be applied and none to have failed. Versions newer than its own are
 * accepted: that is the previous version running while a rollout is in progress. Baseline migrations do not count:
 * they only shortcut an empty database. The check only reads; it never changes the schema.</p>
 */
public final class SchemaVersionGuard {

    private static final int LISTED_VERSIONS = 10;

    private SchemaVersionGuard() {
    }

    /**
     * Verifies the schema history.
     *
     * @param dataSource connection to the database, with the application account
     * @param locations  the same migration locations the application would migrate with
     * @throws SchemaNotReadyException when a migration is pending or failed
     */
    public static void verify(DataSource dataSource, String... locations) {
        Objects.requireNonNull(dataSource, "dataSource");
        var flyway = Flyway.configure().dataSource(dataSource).locations(locations).load();
        var pending = new ArrayList<String>();
        var failed = new ArrayList<String>();
        for (MigrationInfo migration : flyway.info().all()) {
            if (isBaseline(migration)) {
                continue;
            }
            var state = migration.getState();
            if (state.isFailed()) {
                failed.add(label(migration));
            } else if (state == MigrationState.PENDING || state == MigrationState.IGNORED) {
                pending.add(label(migration));
            }
        }
        if (pending.isEmpty() && failed.isEmpty()) {
            return;
        }
        var message = new StringBuilder("The database schema is not ready for this version.");
        if (!pending.isEmpty()) {
            message.append(" Missing migrations: ").append(summary(pending)).append('.');
        }
        if (!failed.isEmpty()) {
            message.append(" Failed migrations: ").append(summary(failed)).append('.');
        }
        message.append(" Run the migration step before starting the application.");
        throw new SchemaNotReadyException(message.toString());
    }

    /** Baseline migrations only shortcut an empty database; the normal versions stay pending there. */
    private static boolean isBaseline(MigrationInfo migration) {
        var script = migration.getScript();
        if (script == null) {
            return false;
        }
        var name = script.substring(Math.max(script.lastIndexOf('/'), script.lastIndexOf('\\')) + 1);
        return name.length() > 1 && name.charAt(0) == 'B' && Character.isDigit(name.charAt(1));
    }

    private static String label(MigrationInfo migration) {
        return migration.getVersion() == null ? migration.getDescription() : migration.getVersion().getVersion();
    }

    private static String summary(List<String> versions) {
        if (versions.size() <= LISTED_VERSIONS) {
            return String.join(", ", versions);
        }
        return versions.size() + " migrations, " + versions.get(0) + " to " + versions.get(versions.size() - 1)
                + " (first " + versions.stream().limit(3).collect(Collectors.joining(", ")) + ")";
    }

    /** The schema is behind the application. */
    public static final class SchemaNotReadyException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        SchemaNotReadyException(String message) {
            super(message);
        }
    }
}
