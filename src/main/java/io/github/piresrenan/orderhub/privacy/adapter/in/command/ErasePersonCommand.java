package io.github.piresrenan.orderhub.privacy.adapter.in.command;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.env.MapPropertySource;

import io.github.piresrenan.orderhub.privacy.application.port.in.ErasePersonUseCase;

/**
 * Offline, one-shot command that erases one person (ADR-0033). It is meant to run with the migration account: the
 * application account cannot do what it does.
 *
 * <p>The request comes from standard input only, never from arguments that would show in process listings: one line
 * with a {@code userId}, or two lines with issuer and subject. The only output is one line,
 * {@code ERASE_PERSON: <RESULT>}, followed for an erasure by the receipt: internal identifier, date and counts.
 * Logging is discarded and no failure is rendered. Every background task is off.</p>
 */
public final class ErasePersonCommand {

    /** First launch argument that selects this command instead of the HTTP server. */
    public static final String NAME = "erase-person";

    static final String OUTPUT_PREFIX = "ERASE_PERSON: ";

    static final String LOGGING_CONFIG = "classpath:io/github/piresrenan/orderhub/privacy/erase-person-logback.xml";

    private static final Map<String, Object> COMMAND_OVERRIDES = Map.ofEntries(
            Map.entry("logging.config", LOGGING_CONFIG),
            Map.entry("logging.level.root", "OFF"),
            Map.entry("spring.main.banner-mode", "off"),
            Map.entry("spring.main.log-startup-info", "false"),
            Map.entry("spring.flyway.enabled", "false"),
            Map.entry("spring.modulith.events.republish-outstanding-events-on-restart", "false"),
            Map.entry("orderhub.analytics.housekeeping.enabled", "false"),
            Map.entry("orderhub.workforce.staff-label-purge.enabled", "false"),
            Map.entry("orderhub.users.proof-purge.enabled", "false"),
            Map.entry("orderhub.customers.proof-purge.enabled", "false"),
            Map.entry("orderhub.workforce.proof-purge.enabled", "false"),
            Map.entry("spring.ssl.bundle.pem.orderhub-server.keystore.certificate", ""),
            Map.entry("spring.ssl.bundle.pem.orderhub-server.keystore.private-key", ""));

    private ErasePersonCommand() {
    }

    /** Stable process results; the names are the only words the command prints. */
    public enum Result {
        ERASED(0),
        PERSISTENCE_FAILURE(1),
        INVALID_INPUT(2),
        UNKNOWN_PERSON(3),
        MEMBERSHIP_NOT_ENDED(4),
        ADMINISTRATIVE_GRANT(5);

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
     * Runs one erasure in a non-web application context. Never terminates the JVM.
     *
     * @param application Spring Boot application source
     * @param args        remaining launch arguments (Spring configuration only)
     * @param in          the request
     * @param out         destination of the single outcome line
     * @return the classified result
     */
    public static Result run(Class<?> application, String[] args, InputStream in, PrintStream out) {
        Objects.requireNonNull(application, "application");
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(out, "out");
        var line = new StringBuilder();
        var result = execute(application, args == null ? new String[0] : args, in, line);
        out.println(OUTPUT_PREFIX + result.name() + line);
        out.flush();
        return result;
    }

    private static Result execute(Class<?> application, String[] args, InputStream in, StringBuilder line) {
        List<String> request;
        UUID userId;
        try {
            request = read(in);
            userId = request.size() == 1 ? userId(request.getFirst()) : null;
        } catch (IOException | IllegalArgumentException invalid) {
            return Result.INVALID_INPUT;
        }
        try {
            var app = new SpringApplication(application);
            app.setWebApplicationType(WebApplicationType.NONE);
            app.setBannerMode(Banner.Mode.OFF);
            app.setLogStartupInfo(false);
            app.addListeners(new CommandOverrides());
            try (var context = app.run(args)) {
                var erasure = context.getBean(ErasePersonUseCase.class);
                var done = userId != null ? erasure.eraseUser(userId)
                        : erasure.eraseIdentity(request.get(0), request.get(1));
                var receipt = done.receipt();
                if (receipt != null) {
                    line.append(" userId=").append(receipt.userId()).append(" erasedAt=").append(receipt.erasedAt())
                            .append(" identities=").append(receipt.identities())
                            .append(" pseudonyms=").append(receipt.pseudonyms())
                            .append(" proofs=").append(receipt.proofs()).append(" labels=").append(receipt.labels());
                }
                return Result.valueOf(done.outcome().name());
            }
        } catch (RuntimeException failure) {
            // The transaction committed nothing. The cause is not rendered: it can carry identity values or SQL.
            return Result.PERSISTENCE_FAILURE;
        }
    }

    /** One or two non-empty lines and nothing else. */
    private static List<String> read(InputStream in) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        var lines = new ArrayList<String>();
        for (var next = reader.readLine(); next != null; next = reader.readLine()) {
            if (next.isEmpty() || next.length() > 1024 || lines.size() == 2) {
                throw new IllegalArgumentException("Invalid request");
            }
            lines.add(next);
        }
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("Invalid request");
        }
        return lines;
    }

    /** A canonical identifier, so a mistyped one is refused before anything starts. */
    private static UUID userId(String value) {
        var parsed = UUID.fromString(value);
        if (!parsed.toString().equals(value)) {
            throw new IllegalArgumentException("Invalid request");
        }
        return parsed;
    }

    /**
     * Installs the command overrides as the highest-precedence property source after configuration
     * post-processing and before the logging system reads its levels.
     */
    private static final class CommandOverrides implements ApplicationListener<ApplicationEnvironmentPreparedEvent>, Ordered {

        /** Places the overrides first so no external source can re-enable logging or background work. */
        @Override
        public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
            event.getEnvironment().getPropertySources()
                    .addFirst(new MapPropertySource("orderhub-erase-person-command", COMMAND_OVERRIDES));
        }

        /** Runs after environment post-processors (HIGHEST+10) and before logging (HIGHEST+20). */
        @Override
        public int getOrder() {
            return Ordered.HIGHEST_PRECEDENCE + 15;
        }
    }
}
