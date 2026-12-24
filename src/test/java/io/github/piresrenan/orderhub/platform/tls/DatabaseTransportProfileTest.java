package io.github.piresrenan.orderhub.platform.tls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.util.FileSystemUtils;

import io.github.piresrenan.orderhub.OrderHubApplication;
import io.github.piresrenan.orderhub.migration.MigrateCommand;

/**
 * Why: the database connection is the most valuable one the application opens, and it must meet the same transport
 * profile as the listener: TLS 1.3, one cipher suite, a certificate on P-384 from the expected authority and for the
 * expected name, with the login bound to the channel.
 * Scenario: a PostgreSQL server that only serves that profile, reached by the JDBC driver under the JVM properties of
 * the test run and by the real {@code migrate} command launched with the properties of the image entry point.
 * Covers: the accepted connection, a certificate of another authority, another name, plaintext, and the command with
 * and without the entry point properties.
 * Prevents: a connection that is not authenticated by the certificate or that falls back to a weaker session.
 */
class DatabaseTransportProfileTest {

    private static Path root;
    private static TlsPostgreSql database;
    private static SyntheticTlsMaterial foreign;

    @BeforeAll
    static void start() throws Exception {
        root = Files.createTempDirectory("orderhub-database-tls");
        database = TlsPostgreSql.start(Files.createDirectory(root.resolve("database")));
        foreign = SyntheticTlsMaterial.generate(
                Files.createDirectory(root.resolve("foreign")), "Unrelated Synthetic Database CA", TlsPostgreSql.NAME);
    }

    @AfterAll
    static void stop() throws Exception {
        if (database != null) {
            database.close();
        }
        FileSystemUtils.deleteRecursively(root);
    }

    @Test
    void theConnectionIsTls13WithTheOneCipherSuiteAndAVerifiedCertificate() throws Exception {
        var url = database.url(TlsPostgreSql.NAME, database.material().caCertificate());

        assertThat(TlsPostgreSql.connectAndDescribe(url)).isEqualTo("TLSv1.3 TLS_AES_256_GCM_SHA384");
    }

    @Test
    void aCertificateOfAnotherAuthorityIsRefused() {
        var url = database.url(TlsPostgreSql.NAME, foreign.caCertificate());

        assertThatThrownBy(() -> TlsPostgreSql.connectAndDescribe(url))
                .isInstanceOf(SQLException.class)
                .hasStackTraceContaining("PKIX path");
    }

    @Test
    void aCertificateForAnotherNameIsRefused() {
        var url = database.url("127.0.0.1", database.material().caCertificate());

        assertThatThrownBy(() -> TlsPostgreSql.connectAndDescribe(url))
                .isInstanceOf(SQLException.class)
                .hasStackTraceContaining("could not be verified");
    }

    @Test
    void aConnectionWithoutTlsIsRefusedByTheServer() {
        var url = "jdbc:postgresql://" + TlsPostgreSql.NAME + ":" + database.port() + "/" + TlsPostgreSql.DATABASE
                + "?sslmode=disable";

        assertThatThrownBy(() -> TlsPostgreSql.connectAndDescribe(url))
                .isInstanceOf(SQLException.class)
                .hasStackTraceContaining("pg_hba.conf");
    }

    @Test
    void theMigrateCommandConnectsWithThePropertiesOfTheEntryPointAndNotWithoutThem() throws Exception {
        var url = database.url(TlsPostgreSql.NAME, database.material().caCertificate());

        var withProfile = migrate(RetainedStartupProfileTest.entryPointProperties(), url);
        assertThat(withProfile.output().strip()).isEqualTo("MIGRATE: MIGRATED");
        assertThat(withProfile.exitCode()).isZero();

        var withoutProfile = migrate(List.of(), url);
        assertThat(withoutProfile.output().strip()).startsWith("MIGRATE: FAILED stage=connect");
        assertThat(withoutProfile.exitCode()).isEqualTo(1);

        var otherAuthority = migrate(RetainedStartupProfileTest.entryPointProperties(),
                database.url(TlsPostgreSql.NAME, foreign.caCertificate()));
        assertThat(otherAuthority.output().strip()).startsWith("MIGRATE: FAILED stage=connect");
    }

    private static Result migrate(List<String> jvmProperties, String url) throws Exception {
        var command = new ArrayList<String>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        command.addAll(jvmProperties);
        command.addAll(List.of("-cp", System.getProperty("java.class.path"),
                OrderHubApplication.class.getName(), MigrateCommand.NAME,
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=" + TlsPostgreSql.USERNAME,
                "--spring.datasource.password=" + TlsPostgreSql.PASSWORD,
                "--spring.datasource.hikari.connection-timeout=5000"));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(180, TimeUnit.SECONDS)).as("command process terminated").isTrue();
        return new Result(process.exitValue(), output);
    }

    private record Result(int exitCode, String output) {
    }
}
