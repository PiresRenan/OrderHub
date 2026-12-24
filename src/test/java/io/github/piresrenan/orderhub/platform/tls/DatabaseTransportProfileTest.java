package io.github.piresrenan.orderhub.platform.tls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.util.FileSystemUtils;

import io.github.piresrenan.orderhub.OrderHubApplication;
import io.github.piresrenan.orderhub.bootstrap.adapter.in.command.FirstOperatorBootstrapCommand;
import io.github.piresrenan.orderhub.migration.MigrateCommand;

/**
 * Why: the database connection is the most valuable one the application opens, and it must meet the same transport
 * profile as the listener: TLS 1.3, one cipher suite, a certificate on P-384 from the expected authority and for the
 * expected name, with the login bound to the channel.
 * Scenario: a PostgreSQL server that only serves that profile, reached by the JDBC driver under the JVM properties of
 * the test run and by the real {@code migrate} command launched with the properties of the image entry point.
 * Covers: the accepted connection, a certificate of another authority, another name or another kind of key, plaintext,
 * and the command with and without the entry point properties.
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
    void aCertificateWithAnRsaKeyIsRefused() throws Exception {
        // Why: verify-full checks the authority and the name, not the kind of the key.
        // Covers: a server like the other in everything, whose certificate has an RSA key.
        // Prevents: a database that authenticates outside the profile without anyone noticing.
        var material = SyntheticTlsMaterial.generateWithRsaKey(
                Files.createDirectory(root.resolve("rsa")), "OrderHub Synthetic Database CA", TlsPostgreSql.NAME);
        try (var outside = TlsPostgreSql.start(material)) {
            var url = outside.url(TlsPostgreSql.NAME, material.caCertificate());

            assertThatThrownBy(() -> TlsPostgreSql.connectAndDescribe(url))
                    .isInstanceOf(SQLException.class)
                    .hasStackTraceContaining("handshake_failure");
        }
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

    @Test
    void theRetainedMigrationConnectsWithinTheProfileAndRefusesAWeakerUrl() throws Exception {
        // Why: the Job holds the owner credential, so it is at least as strict as the application.
        // Covers: the Job as deployed (entry point properties, retained profile), and the same Job with a URL this
        // server accepts but that does not verify the certificate.
        // Prevents: a migration that works over a connection the application would refuse.
        var url = database.url(TlsPostgreSql.NAME, database.material().caCertificate());
        var properties = RetainedStartupProfileTest.entryPointProperties();

        var asDeployed = migrate(properties, url, "--spring.profiles.active=retained");
        assertThat(asDeployed.output().strip()).isEqualTo("MIGRATE: MIGRATED");

        var weaker = url.replace("sslmode=verify-full", "sslmode=require");
        assertThat(weaker).isNotEqualTo(url);
        var refused = migrate(properties, weaker, "--spring.profiles.active=retained");
        assertThat(refused.output().strip()).isEqualTo("MIGRATE: FAILED stage=configuration");
        assertThat(refused.exitCode()).isEqualTo(1);
    }

    @Test
    void theFirstOperatorCommandCompletesWithinTheProfileOfTheRetainedDeployment() throws Exception {
        // Why: the runbook tells the operator to run it with the retained profile and the entry point of the image.
        // Covers: the whole ceremony over the verified connection, without the TLS files of the listener.
        // Prevents: a documented command that the profile itself makes impossible.
        var url = database.url(TlsPostgreSql.NAME, database.material().caCertificate());
        var properties = RetainedStartupProfileTest.entryPointProperties();
        assertThat(migrate(properties, url).output().strip()).isEqualTo("MIGRATE: MIGRATED");
        var receipt = Files.writeString(root.resolve("receipt.json"),
                "{\"issuer\":\"https://identity.command.test\",\"subject\":\"first-operator\"}");

        var result = command(properties, FirstOperatorBootstrapCommand.NAME, url,
                "--spring.profiles.active=retained",
                "--orderhub.security.jwt.token-profile=GENERIC",
                "--orderhub.security.jwt.algorithms=ML-DSA-87",
                "--orderhub.security.jwt.issuer=https://identity.command.test",
                "--orderhub.security.jwt.audience=orderhub-api-test",
                "--orderhub.security.jwt.jwk-set-uri=https://identity.command.test/jwks",
                "--" + FirstOperatorBootstrapCommand.RECEIPT_FILE + "=" + receipt,
                "--" + FirstOperatorBootstrapCommand.OPERATION_ID + "=" + UUID.randomUUID());

        assertThat(result.output().strip()).isEqualTo("FIRST_OPERATOR_BOOTSTRAP: COMPLETED");
        assertThat(result.exitCode()).isZero();
    }

    private static Result migrate(List<String> jvmProperties, String url, String... more) throws Exception {
        return command(jvmProperties, MigrateCommand.NAME, url, more);
    }

    private static Result command(List<String> jvmProperties, String name, String url, String... more) throws Exception {
        var command = new ArrayList<String>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        command.addAll(jvmProperties);
        command.addAll(List.of("-cp", System.getProperty("java.class.path"),
                OrderHubApplication.class.getName(), name,
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=" + TlsPostgreSql.USERNAME,
                "--spring.datasource.password=" + TlsPostgreSql.PASSWORD,
                "--spring.datasource.hikari.connection-timeout=5000"));
        command.addAll(List.of(more));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(180, TimeUnit.SECONDS)).as("command process terminated").isTrue();
        return new Result(process.exitValue(), output);
    }

    private record Result(int exitCode, String output) {
    }
}
