package io.github.piresrenan.orderhub.platform.tls;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

/**
 * A disposable PostgreSQL server that serves the transport profile of the deployment, for tests.
 *
 * <p>The server speaks TLS 1.3 only, with the single cipher suite and the ML-KEM-1024 groups of the profile, a
 * certificate on ECDSA P-384 for {@code localhost} signed by a synthetic CA, and accepts nothing but {@code hostssl}
 * connections with a SCRAM password (so a channel binding can be required). Everything in it is synthetic.</p>
 */
final class TlsPostgreSql implements AutoCloseable {

    static final String DATABASE = "orderhub_tls_test";
    static final String USERNAME = "orderhub_tls_test";
    static final String PASSWORD = "synthetic-test-password";
    /** The only name in the certificate. */
    static final String NAME = "localhost";

    private static final DockerImageName IMAGE = DockerImageName.parse(
            "postgres:18.6-trixie@sha256:4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280");

    private static final String START = """
            set -e
            install -d -o postgres -g postgres -m 0700 /tls
            install -o postgres -g postgres -m 0600 /tls-source/tls.key /tls/tls.key
            install -o postgres -g postgres -m 0644 /tls-source/tls.crt /tls/tls.crt
            exec docker-entrypoint.sh "$@"
            """;

    private static final String ONLY_SSL = """
            #!/bin/sh
            printf 'local all all trust\\nhostssl all all all scram-sha-256\\n' > "$PGDATA/pg_hba.conf"
            """;

    private final SyntheticTlsMaterial material;
    private final GenericContainer<?> container;

    private TlsPostgreSql(SyntheticTlsMaterial material, GenericContainer<?> container) {
        this.material = material;
        this.container = container;
    }

    /**
     * Starts the server with certificates generated in the given directory.
     *
     * @param directory empty temporary directory owned by the caller
     * @return the running server
     * @throws Exception when the material cannot be generated or the container does not start
     */
    static TlsPostgreSql start(Path directory) throws Exception {
        return start(SyntheticTlsMaterial.generate(directory, "OrderHub Synthetic Database CA", NAME));
    }

    /**
     * Starts the server with the given certificate, which may be outside the profile.
     *
     * @param material authority, certificate and key of the server
     * @return the running server
     * @throws Exception when the material cannot be read or the container does not start
     */
    static TlsPostgreSql start(SyntheticTlsMaterial material) throws Exception {
        var container = new GenericContainer<>(IMAGE)
                .withEnv(Map.of("POSTGRES_DB", DATABASE, "POSTGRES_USER", USERNAME, "POSTGRES_PASSWORD", PASSWORD))
                .withExposedPorts(5432)
                .withCopyToContainer(Transferable.of(Files.readAllBytes(material.serverCertificate())),
                        "/tls-source/tls.crt")
                .withCopyToContainer(Transferable.of(Files.readAllBytes(material.serverPrivateKey())),
                        "/tls-source/tls.key")
                .withCopyToContainer(Transferable.of(ONLY_SSL.getBytes(StandardCharsets.UTF_8), 0755),
                        "/docker-entrypoint-initdb.d/00-only-ssl.sh")
                .withCreateContainerCmdModifier(command -> command.withEntrypoint("bash", "-c", START, "bash"))
                .withCommand("postgres",
                        "-c", "ssl=on",
                        "-c", "ssl_cert_file=/tls/tls.crt",
                        "-c", "ssl_key_file=/tls/tls.key",
                        "-c", "ssl_min_protocol_version=TLSv1.3",
                        "-c", "ssl_groups=MLKEM1024:SecP384r1MLKEM1024",
                        "-c", "ssl_tls13_ciphers=TLS_AES_256_GCM_SHA384")
                .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2)
                        .withStartupTimeout(Duration.ofMinutes(3)));
        container.start();
        return new TlsPostgreSql(material, container);
    }

    SyntheticTlsMaterial material() {
        return material;
    }

    int port() {
        return container.getMappedPort(5432);
    }

    /**
     * A JDBC URL with the settings the retained profile requires.
     *
     * @param host the name the client connects to
     * @param trustedCa the CA the client trusts for the database
     * @return the URL, with full verification and a required channel binding
     */
    String url(String host, Path trustedCa) {
        return "jdbc:postgresql://" + host + ":" + port() + "/" + DATABASE
                + "?sslmode=verify-full&channelBinding=require&sslrootcert=" + forward(trustedCa);
    }

    /**
     * Opens a connection and returns the protocol and the cipher suite the server reports for it.
     *
     * @param url JDBC URL
     * @return {@code protocol cipher} as reported by {@code pg_stat_ssl}
     * @throws SQLException when the connection is refused
     */
    static String connectAndDescribe(String url) throws SQLException {
        try (var connection = DriverManager.getConnection(url, USERNAME, PASSWORD);
                var statement = connection.createStatement();
                var rows = statement.executeQuery(
                        "SELECT version || ' ' || cipher FROM pg_stat_ssl WHERE pid = pg_backend_pid()")) {
            return rows.next() ? rows.getString(1) : "no TLS";
        }
    }

    private static String forward(Path path) {
        return path.toAbsolutePath().toString().replace('\\', '/');
    }

    @Override
    public void close() {
        container.stop();
    }
}
