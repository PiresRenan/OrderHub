package io.github.piresrenan.orderhub.migration;

import java.io.PrintStream;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.MapPropertySource;

import io.github.piresrenan.orderhub.security.transport.TlsProfileGuard;

/**
 * Offline, one-shot command that applies the database migrations and nothing else (#68).
 *
 * <p>It starts a context without a web server that contains only the data source and Flyway, with the same
 * migration locations and the same {@code SPRING_DATASOURCE_*} configuration the application reads, runs the
 * migrations while the context starts, closes the context and returns a stable result. Its only output is one line,
 * {@code MIGRATE: <RESULT>}. Logging is replaced by a configuration that discards every event, so neither a
 * connection URL, a user name nor a password can reach the output, and a failure is never rendered.</p>
 *
 * <p>A failure line carries only closed fields, never free text: {@code MIGRATE: FAILED stage=<stage>
 * [version=<version>] [sqlstate=<SQLSTATE>]}, where the stage is {@code configuration}, {@code connect},
 * {@code validate} or {@code migrate}, the version is that of the migration involved and the SQLSTATE is the
 * five-character code of the database error, each only when known. {@link MigrationFailureClassifier} builds it.</p>
 *
 * <p>Under the {@code retained} profile the command holds the schema owner credential, so it refuses the same
 * transport settings the application refuses, before it opens a connection.</p>
 *
 * <p>Deployments run it as a Job with the schema owner credential; the application itself never migrates.</p>
 */
public final class MigrateCommand {

    /** First launch argument that selects this command instead of the HTTP server. */
    public static final String NAME = "migrate";

    /** Prefix of the single outcome line. */
    static final String OUTPUT_PREFIX = "MIGRATE: ";

    /** Command-only Logback configuration whose single appender discards every event. */
    static final String LOGGING_CONFIG = "classpath:io/github/piresrenan/orderhub/migration/migrate-logback.xml";

    private static final Map<String, Object> COMMAND_OVERRIDES = Map.of(
            "logging.config", LOGGING_CONFIG,
            "logging.level.root", "OFF",
            "spring.main.banner-mode", "off",
            "spring.main.log-startup-info", "false",
            "spring.flyway.enabled", "true",
            "spring.flyway.postgresql.transactional-lock", "false");

    private MigrateCommand() {
    }

    /** Stable process results; the names are the only text the command prints. */
    public enum Result {
        MIGRATED(0),
        FAILED(1);

        private final int exitCode;

        Result(int exitCode) {
            this.exitCode = exitCode;
        }

        /**
         * Process exit status for this result.
         *
         * @return stable exit status
         */
        public int exitCode() {
            return exitCode;
        }
    }

    /**
     * Applies the migrations. Never terminates the JVM; the entry point maps the result to the exit status.
     *
     * @param args remaining launch arguments (Spring configuration only)
     * @param out  destination of the single outcome line
     * @return the classified result
     */
    public static Result run(String[] args, PrintStream out) {
        Objects.requireNonNull(out, "out");
        var failure = new AtomicReference<String>();
        var result = execute(args == null ? new String[0] : args, failure);
        out.println(OUTPUT_PREFIX + result.name() + (failure.get() == null ? "" : " " + failure.get()));
        out.flush();
        return result;
    }

    private static Result execute(String[] args, AtomicReference<String> failure) {
        var application = new SpringApplication(MigrationContext.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);
        application.addListeners(new CommandOverrides());
        application.addInitializers(MigrateCommand::requireTransportProfile);
        try (var context = application.run(args)) {
            return Result.MIGRATED;
        } catch (RuntimeException exception) {
            // The cause is deliberately not rendered; it can carry connection details or SQL. Only the closed
            // fields of the classification leave this method.
            failure.set(MigrationFailureClassifier.describe(exception));
            return Result.FAILED;
        }
    }

    private static void requireTransportProfile(ConfigurableApplicationContext context) {
        var environment = context.getEnvironment();
        if (environment.matchesProfiles("retained")) {
            TlsProfileGuard.requireWithoutListener(environment);
        }
    }

    /** The whole context: a data source and Flyway, which migrates as the context starts. */
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class})
    static class MigrationContext {
    }

    /** Installs the overrides as the highest-precedence source before logging reads its levels. */
    private static final class CommandOverrides implements ApplicationListener<ApplicationEnvironmentPreparedEvent>, Ordered {

        @Override
        public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
            event.getEnvironment().getPropertySources()
                    .addFirst(new MapPropertySource("orderhub-migrate-command", COMMAND_OVERRIDES));
        }

        /** Runs after environment post-processors and before logging initializes. */
        @Override
        public int getOrder() {
            return Ordered.HIGHEST_PRECEDENCE + 15;
        }
    }
}
