package io.github.piresrenan.orderhub.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import io.github.piresrenan.orderhub.OrderHubApplication;
import io.github.piresrenan.orderhub.support.DatabaseAccounts;

/**
 * Why: the migration step is a separate process with the schema owner credential, and the application never
 * migrates (#68, OH-034).
 * Scenario: the real entry point launched with the {@code migrate} argument against disposable databases.
 * Covers: a fresh and an already migrated database, an unreachable database, the single output line under hostile
 * logging, and the absence of any connection detail in the output.
 * Prevents: a command that logs a URL or a password, hides a failure, or leaves the schema half migrated.
 */
@Testcontainers
class MigrateCommandTest {
    private static final String HIDDEN = "synthetic-value-that-must-not-appear";
    private static int databases;

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void migratesAFreshDatabaseOnceAndRepeatsWithoutChange() throws Exception {
        var database = database();

        var first = launch(arguments(url(database), DatabaseAccounts.OWNER, DatabaseAccounts.OWNER_PASSWORD));
        assertThat(first.output().strip()).isEqualTo("MIGRATE: MIGRATED");
        assertThat(first.exitCode()).isZero();
        var jdbc = jdbc(database);
        var history = jdbc.queryForList("SELECT version FROM public.flyway_schema_history ORDER BY installed_rank", String.class);
        assertThat(history).startsWith("44", "45", "46", "47");

        var second = launch(arguments(url(database), DatabaseAccounts.OWNER, DatabaseAccounts.OWNER_PASSWORD));
        assertThat(second.output().strip()).isEqualTo("MIGRATE: MIGRATED");
        assertThat(jdbc.queryForList("SELECT version FROM public.flyway_schema_history ORDER BY installed_rank", String.class))
                .isEqualTo(history);
        // The owner migrated, so the application account holds its privileges from the callback.
        assertThat(jdbc.queryForObject("SELECT has_table_privilege('orderhub_app', 'users.users', 'SELECT')", Boolean.class)).isTrue();
    }

    @Test
    void aFailureExitsNonZeroAndPrintsNeitherUrlNorCredentials() throws Exception {
        var args = arguments("jdbc:postgresql://127.0.0.1:1/unreachable_migrate_db", "secret_user_77", HIDDEN);
        args.add("--spring.datasource.hikari.connection-timeout=250");

        var result = launch(args);

        assertThat(result.output().strip()).isEqualTo("MIGRATE: FAILED stage=connect sqlstate=08001");
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.output()).doesNotContain(HIDDEN, "secret_user_77", "127.0.0.1", "unreachable", "jdbc:",
                "Exception", "\tat ", "Hikari", "Flyway", "APPLICATION FAILED", "ERROR", "WARN");
    }

    @Test
    void theRetainedDeploymentRefusesADatabaseUrlOutsideTheTransportProfile() throws Exception {
        // The address is never opened: a connection attempt would say stage=connect.
        var args = arguments("jdbc:postgresql://127.0.0.1:1/unreachable_migrate_db?sslmode=require", "secret_user_77", HIDDEN);
        args.add("--spring.profiles.active=retained");
        args.add("--spring.datasource.hikari.connection-timeout=250");

        var result = launch(args);

        assertThat(result.output().strip()).isEqualTo("MIGRATE: FAILED stage=configuration");
        assertThat(result.exitCode()).isEqualTo(1);
    }

    @Test
    void aWrongPasswordIsAFailureWithoutDetails() throws Exception {
        var database = database();

        var result = launch(arguments(url(database), DatabaseAccounts.OWNER, HIDDEN));

        assertThat(result.output().strip()).isEqualTo("MIGRATE: FAILED stage=connect sqlstate=28P01");
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.output()).doesNotContain(HIDDEN, DatabaseAccounts.OWNER);
    }

    @Test
    void aChangedAppliedMigrationFailsValidationNamingItsVersion(@TempDir Path directory) throws Exception {
        var database = database();
        Files.writeString(directory.resolve("V1__first.sql"), "CREATE TABLE public.guard_probe (id integer);\n");
        var args = arguments(url(database), DatabaseAccounts.OWNER, DatabaseAccounts.OWNER_PASSWORD);
        args.add("--spring.flyway.locations=filesystem:" + directory);
        assertThat(launch(args).output().strip()).isEqualTo("MIGRATE: MIGRATED");

        Files.writeString(directory.resolve("V1__first.sql"), "CREATE TABLE public.guard_probe (id bigint);\n");
        var result = launch(args);

        assertThat(result.output().strip()).isEqualTo("MIGRATE: FAILED stage=validate version=1");
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.output()).doesNotContain("checksum", "guard_probe", HIDDEN);
    }

    @Test
    void aMigrationThatFailsHalfWayReportsItsVersionAndSqlState(@TempDir Path directory) throws Exception {
        var database = database();
        Files.writeString(directory.resolve("V1__first.sql"), "CREATE TABLE public.guard_probe (id integer);\n");
        Files.writeString(directory.resolve("V2__fails.sql"),
                "INSERT INTO public.guard_probe VALUES (1);\nSELECT 1 / 0;\n");
        var args = arguments(url(database), DatabaseAccounts.OWNER, DatabaseAccounts.OWNER_PASSWORD);
        args.add("--spring.flyway.locations=filesystem:" + directory);

        var result = launch(args);

        assertThat(result.output().strip()).isEqualTo("MIGRATE: FAILED stage=migrate version=2 sqlstate=22012");
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.output()).doesNotContain("division", "guard_probe", "INSERT", "SELECT");
    }

    private static String database() {
        var name = "migrate_case_" + (++databases);
        new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()))
                .execute("CREATE DATABASE " + name);
        DatabaseAccounts.install(POSTGRES, name);
        return name;
    }

    private static JdbcTemplate jdbc(String database) {
        return new JdbcTemplate(new DriverManagerDataSource(url(database), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    private static String url(String database) {
        return DatabaseAccounts.url(POSTGRES, database);
    }

    private static List<String> arguments(String url, String user, String password) {
        var args = new ArrayList<>(List.of(
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=" + user,
                "--spring.datasource.password=" + password,
                // Hostile verbosity that a careless environment might carry.
                "--logging.level.root=TRACE", "--logging.level.org.flywaydb=DEBUG", "--logging.level.org.postgresql=TRACE",
                "--logging.level.com.zaxxer.hikari=TRACE", "--logging.config=classpath:does-not-exist.xml",
                "--debug=true", "--trace=true", "--spring.main.banner-mode=console"));
        return args;
    }

    /** Launches the real entry point in a separate JVM and captures everything the process writes. */
    private static ProcessResult launch(List<String> args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"),
                OrderHubApplication.class.getName(), MigrateCommand.NAME));
        command.addAll(args);
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(120, TimeUnit.SECONDS)).as("command process terminated").isTrue();
        return new ProcessResult(process.exitValue(), output);
    }

    private record ProcessResult(int exitCode, String output) {
    }
}
