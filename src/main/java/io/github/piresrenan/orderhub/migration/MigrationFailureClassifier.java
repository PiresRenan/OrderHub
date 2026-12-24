package io.github.piresrenan.orderhub.migration;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.regex.Pattern;

import org.flywaydb.core.api.exception.FlywayValidateException;
import org.flywaydb.core.internal.exception.FlywayMigrateException;
import org.flywaydb.core.internal.exception.FlywaySqlException;

import io.github.piresrenan.orderhub.security.transport.TlsProfileGuard;

/**
 * Reduces a failed migration to closed fields that are safe to print (#68).
 *
 * <p>The exception of a failed migration can carry the connection URL, the user name or SQL, so none of its text is
 * ever used as output. Only three facts leave this class: the stage ({@code configuration}, {@code connect},
 * {@code validate} or {@code migrate}), the version of the migration involved and the five-character SQLSTATE, each
 * checked against a fixed pattern before it is written. A fact that is missing or does not match the pattern is left out.</p>
 */
final class MigrationFailureClassifier {

    private static final Pattern SQLSTATE = Pattern.compile("[0-9A-Z]{5}");
    private static final Pattern VERSION = Pattern.compile("[0-9]+(?:\\.[0-9]+){0,3}");
    private static final Pattern VERSION_IN_VALIDATION = Pattern.compile("migration version ([0-9]+(?:\\.[0-9]+){0,3})");
    private static final int MAX_CAUSES = 25;

    private MigrationFailureClassifier() {
    }

    /**
     * Describes a failure as {@code stage=... [version=...] [sqlstate=...]}.
     *
     * @param failure the exception that ended the migration
     * @return the closed-field description; never free text
     */
    static String describe(Throwable failure) {
        var chain = chain(failure);
        if (chain.stream().anyMatch(TlsProfileGuard.ProfileNotMetException.class::isInstance)) {
            return line("configuration", null, null);
        }
        for (var cause : chain) {
            if (cause instanceof FlywayMigrateException migration) {
                var version = migration.getMigration() == null || migration.getMigration().getVersion() == null
                        ? null : migration.getMigration().getVersion().getVersion();
                return line("migrate", version, migration.getSqlState() != null ? migration.getSqlState()
                        : sqlState(chain));
            }
        }
        for (var cause : chain) {
            if (cause instanceof FlywayValidateException validation) {
                var matcher = VERSION_IN_VALIDATION.matcher(String.valueOf(validation.getMessage()));
                return line("validate", matcher.find() ? matcher.group(1) : null, null);
            }
        }
        // Anything else stopped the context before a migration ran: the data source or the connection.
        return line("connect", null, sqlState(chain));
    }

    private static ArrayList<Throwable> chain(Throwable failure) {
        var chain = new ArrayList<Throwable>();
        for (var cause = failure; cause != null && chain.size() < MAX_CAUSES && !chain.contains(cause);
                cause = cause.getCause()) {
            chain.add(cause);
        }
        return chain;
    }

    private static String sqlState(Iterable<Throwable> chain) {
        for (var cause : chain) {
            var state = cause instanceof SQLException sql ? sql.getSQLState()
                    : cause instanceof FlywaySqlException flyway ? flyway.getSqlState() : null;
            if (state != null && SQLSTATE.matcher(state).matches()) {
                return state;
            }
        }
        return null;
    }

    private static String line(String stage, String version, String sqlState) {
        var line = new StringBuilder("stage=").append(stage);
        if (version != null && VERSION.matcher(version).matches()) {
            line.append(" version=").append(version);
        }
        if (sqlState != null && SQLSTATE.matcher(sqlState).matches()) {
            line.append(" sqlstate=").append(sqlState);
        }
        return line.toString();
    }
}
