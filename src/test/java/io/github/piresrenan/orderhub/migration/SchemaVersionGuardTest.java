package io.github.piresrenan.orderhub.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import io.github.piresrenan.orderhub.OrderHubApplication;
import io.github.piresrenan.orderhub.support.DatabaseAccounts;

/**
 * Why: an application that does not migrate must not start against a schema that is behind it, and must accept a
 * schema that is ahead of it, which is the previous version running during a rollout (#68, OH-034).
 * Scenario: real PostgreSQL databases at different Flyway histories, read with the application account.
 * Covers: a pending migration, a failed migration, a complete history, a newer version, the missing-history case
 * and the wiring that turns the guard on when Flyway is off and keeps it off for commands.
 * Prevents: a guard that accepts a pending migration, refuses a newer schema, or needs the owner credential.
 */
@Testcontainers
class SchemaVersionGuardTest {
    private static final String[] LOCATIONS = {"classpath:db/migration", "classpath:db/baseline"};
    private static int databases;

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @TempDir
    Path directory;

    @Test
    void aPendingMigrationIsRefusedAndTheMessageNamesTheMissingVersions() {
        var database = database("45");

        assertThatThrownBy(() -> SchemaVersionGuard.verify(app(database), LOCATIONS))
                .isInstanceOf(SchemaVersionGuard.SchemaNotReadyException.class)
                .hasMessageContaining("Missing migrations: 27 migrations, 46 to 72 (first 46, 47, 48).")
                .hasMessageNotContaining("Failed migrations");
    }

    @Test
    void aDatabaseMigratedVersionByVersionIsCompleteAlthoughTheBaselineIsListedAsIgnored() {
        var database = database(null, "classpath:db/migration");

        assertThatCode(() -> SchemaVersionGuard.verify(app(database), LOCATIONS)).doesNotThrowAnyException();
    }

    @Test
    void aDatabaseMigratedVersionByVersionAndStoppedAtV47IsRefusedWithTheExactList() {
        var database = database("47", "classpath:db/migration");

        assertThatThrownBy(() -> SchemaVersionGuard.verify(app(database), LOCATIONS))
                .isInstanceOf(SchemaVersionGuard.SchemaNotReadyException.class)
                .hasMessageContaining("Missing migrations: 25 migrations, 48 to 72 (first 48, 49, 50).")
                .hasMessageNotContaining("Failed migrations");
    }

    @Test
    void anEmptyDatabaseIsRefusedWithEveryVersionAfterTheBaselinePending() {
        var name = "guard_empty_" + (++databases);
        new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()))
                .execute("CREATE DATABASE " + name);
        DatabaseAccounts.install(POSTGRES, name);
        // The owner reads the empty history; the baseline is a shortcut for the migrator, so the versions after it stay pending.
        assertThatThrownBy(() -> SchemaVersionGuard.verify(owner(name), LOCATIONS))
                .isInstanceOf(SchemaVersionGuard.SchemaNotReadyException.class)
                .hasMessageContaining("Missing migrations: 28 migrations, 45 to 72 (first 45, 46, 47).");
    }

    @Test
    void aCompleteHistoryPassesWithTheApplicationAccount() {
        var database = database(null);

        assertThatCode(() -> SchemaVersionGuard.verify(app(database), LOCATIONS)).doesNotThrowAnyException();
    }

    @Test
    void aFailedMigrationIsRefused() {
        var database = database(null);
        new JdbcTemplate(admin(database)).update("UPDATE public.flyway_schema_history SET success = false WHERE version = '47'");

        assertThatThrownBy(() -> SchemaVersionGuard.verify(app(database), LOCATIONS))
                .isInstanceOf(SchemaVersionGuard.SchemaNotReadyException.class)
                .hasMessageContaining("Failed migrations: 47");
    }

    @Test
    void aNewerSchemaIsAccepted() throws Exception {
        var database = database(null);
        var newer = directory.resolve("V9999__newer_than_this_version.sql");
        Files.writeString(newer, "CREATE TABLE public.newer_probe (id integer PRIMARY KEY);\n");
        Flyway.configure().configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false")).dataSource(owner(database))
                .locations(LOCATIONS[0], LOCATIONS[1], "filesystem:" + directory.toAbsolutePath()).load().migrate();
        assertThat(new JdbcTemplate(admin(database)).queryForObject(
                "SELECT max(version::int) FROM public.flyway_schema_history", Integer.class)).isEqualTo(9999);

        assertThatCode(() -> SchemaVersionGuard.verify(app(database), LOCATIONS)).doesNotThrowAnyException();
    }

    @Test
    void anEmptyDatabaseIsRefused() {
        var name = "guard_empty_" + (++databases);
        new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()))
                .execute("CREATE DATABASE " + name);
        DatabaseAccounts.install(POSTGRES, name);
        // The application account cannot read a history table that does not exist: the guard refuses either way.
        assertThatThrownBy(() -> SchemaVersionGuard.verify(app(name), LOCATIONS)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void theApplicationRefusesToStartBehindTheSchemaWhenItDoesNotMigrate() {
        var database = database("45");

        assertThatThrownBy(() -> start(database, "--spring.flyway.enabled=false"))
                .hasStackTraceContaining("Missing migrations: 27 migrations, 46 to 72 (first 46, 47, 48).");
    }

    @Test
    void theApplicationStartsOnAMigratedSchemaAndCommandsSkipTheGuard() {
        var database = database(null);
        try (var context = start(database, "--spring.flyway.enabled=false")) {
            assertThat(context.isRunning()).isTrue();
        }
        var behind = database("45");
        try (var context = start(behind, "--spring.flyway.enabled=false", "--orderhub.schema.guard.enabled=false")) {
            assertThat(context.isRunning()).isTrue();
        }
    }

    private static org.springframework.context.ConfigurableApplicationContext start(String database, String... extra) {
        var args = new java.util.ArrayList<>(java.util.List.of(
                "--server.port=0",
                "--spring.datasource.url=" + DatabaseAccounts.url(POSTGRES, database),
                "--spring.datasource.username=" + DatabaseAccounts.APP,
                "--spring.datasource.password=" + DatabaseAccounts.APP_PASSWORD,
                "--orderhub.security.jwt.token-profile=GENERIC",
                "--orderhub.security.jwt.algorithms=RS256",
                "--orderhub.security.jwt.issuer=https://issuer.orderhub.test",
                "--orderhub.security.jwt.audience=orderhub-api-test",
                "--orderhub.security.jwt.jwk-set-uri=http://127.0.0.1:1/test-only-jwks",
                "--orderhub.analytics.housekeeping.enabled=false",
                "--spring.modulith.events.republish-outstanding-events-on-restart=false"));
        args.addAll(java.util.List.of(extra));
        var application = new SpringApplication(OrderHubApplication.class);
        application.setWebApplicationType(WebApplicationType.SERVLET);
        application.setDefaultProperties(Map.of("spring.main.banner-mode", "off"));
        return application.run(args.toArray(String[]::new));
    }

    /** Creates a database with both accounts and migrates it as the owner, optionally only to a target version. */
    private static String database(String target) {
        return database(target, LOCATIONS);
    }

    private static String database(String target, String... locations) {
        var name = "guard_case_" + (++databases);
        new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()))
                .execute("CREATE DATABASE " + name);
        DatabaseAccounts.install(POSTGRES, name);
        var flyway = Flyway.configure().configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false")).dataSource(owner(name)).locations(locations);
        if (target != null) {
            flyway.target(target);
        }
        flyway.load().migrate();
        return name;
    }

    private static DriverManagerDataSource app(String database) {
        return new DriverManagerDataSource(DatabaseAccounts.url(POSTGRES, database), DatabaseAccounts.APP,
                DatabaseAccounts.APP_PASSWORD);
    }

    private static DriverManagerDataSource owner(String database) {
        return new DriverManagerDataSource(DatabaseAccounts.url(POSTGRES, database), DatabaseAccounts.OWNER,
                DatabaseAccounts.OWNER_PASSWORD);
    }

    private static DriverManagerDataSource admin(String database) {
        return new DriverManagerDataSource(DatabaseAccounts.url(POSTGRES, database), POSTGRES.getUsername(),
                POSTGRES.getPassword());
    }
}
