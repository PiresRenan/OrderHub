package io.github.piresrenan.orderhub.platform.tls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.github.piresrenan.orderhub.OrderHubApplication;

/**
 * Proves the retained profile fails closed rather than downgrading to HTTP
 * when deployment-owned TLS material is absent or unusable.
 *
 * <p>These contexts fail while creating the web server, before any datasource
 * connection is attempted, so no database fixture is required.</p>
 */
@ExtendWith(OutputCaptureExtension.class)
class RetainedHttpsFailClosedTest {

    /** A database URL that meets the transport profile; nothing listens there, and no test reaches it. */
    private static final String PROFILE_URL =
            "jdbc:postgresql://127.0.0.1:1/unreachable?sslmode=verify-full&channelBinding=require"
                    + "&sslrootcert=/unreachable/ca.crt";

    private static final String KEY_CANARY =
            "ORDERHUB-SYNTHETIC-PRIVATE-KEY-CANARY-7f3c";

    @TempDir
    private Path directory;

    /**
     * Why: a retained replica without its Secret must not serve HTTP.
     * Covers: the retained profile with its committed default mount paths,
     * which do not exist outside the container.
     * Prevents: silent plaintext fallback when the Secret mount is missing.
     */
    @Test
    void refusesStartupWhenRetainedMaterialIsAbsent() {
        assertThatThrownBy(() -> start(Map.of()))
                .isNotInstanceOf(AssertionError.class)
                .hasStackTraceContaining("tls.crt");
    }

    /**
     * Why: certificate and key are both mandatory.
     * Covers: a present certificate with a missing private key.
     * Prevents: partial material yielding an HTTP or unauthenticated listener.
     */
    @Test
    void refusesStartupWhenPrivateKeyIsMissing() throws Exception {
        var material = SyntheticTlsMaterial.generate(
                directory, "Fail Closed CA", RetainedHttpsTransportTest.SERVICE_IDENTITY);

        assertThatThrownBy(() -> start(Map.of(
                "spring.ssl.bundle.pem.orderhub-server.keystore.certificate",
                material.serverCertificate().toUri().toString(),
                "spring.ssl.bundle.pem.orderhub-server.keystore.private-key",
                directory.resolve("absent.key").toUri().toString())))
                .isNotInstanceOf(AssertionError.class)
                .hasStackTraceContaining("absent.key");
    }

    /**
     * Why: startup diagnostics must not disclose key material.
     * Covers: an unreadable private-key file seeded with a recognizable canary.
     * Prevents: private-key bytes reaching logs or exception output.
     */
    @Test
    void refusesMalformedKeyWithoutLeakingIt(CapturedOutput output) throws Exception {
        var material = SyntheticTlsMaterial.generate(
                directory, "Canary CA", RetainedHttpsTransportTest.SERVICE_IDENTITY);
        var key = Files.writeString(directory.resolve("canary.key"),
                SyntheticTlsMaterial.pem("PRIVATE KEY", KEY_CANARY));

        assertThatThrownBy(() -> start(Map.of(
                "spring.ssl.bundle.pem.orderhub-server.keystore.certificate",
                material.serverCertificate().toUri().toString(),
                "spring.ssl.bundle.pem.orderhub-server.keystore.private-key",
                key.toUri().toString())))
                .isNotInstanceOf(AssertionError.class)
                .satisfies(failure -> assertThat(stackTrace(failure)).doesNotContain(KEY_CANARY));

        assertThat(output.getAll()).doesNotContain(KEY_CANARY);
    }

    /**
     * Why: the listener must offer TLS 1.3 only, whatever a deployment writes.
     * Covers: a bundle that enables TLS 1.2 as well, read back from what Tomcat enabled.
     * Prevents: a downgrade to TLS 1.2 through a configuration change.
     */
    @Test
    void refusesAListenerThatEnablesTls12() throws Exception {
        var material = SyntheticTlsMaterial.generate(
                directory, "Protocol CA", RetainedHttpsTransportTest.SERVICE_IDENTITY);

        assertThatThrownBy(() -> start(withMaterial(material, Map.of(
                "spring.ssl.bundle.pem.orderhub-server.options.enabled-protocols", "TLSv1.3,TLSv1.2"))))
                .isNotInstanceOf(AssertionError.class)
                .hasStackTraceContaining("spring.ssl.bundle.pem.orderhub-server.options.enabled-protocols must be TLSv1.3")
                .hasStackTraceContaining("has TLSv1.2, TLSv1.3");
    }

    /**
     * Why: the listener must offer the one cipher suite of the profile.
     * Covers: a bundle that adds an AES-128 suite, read back from what Tomcat enabled.
     * Prevents: a weaker suite negotiated through a configuration change.
     */
    @Test
    void refusesAListenerThatEnablesAnotherCipherSuite() throws Exception {
        var material = SyntheticTlsMaterial.generate(
                directory, "Cipher CA", RetainedHttpsTransportTest.SERVICE_IDENTITY);

        assertThatThrownBy(() -> start(withMaterial(material, Map.of(
                "spring.ssl.bundle.pem.orderhub-server.options.ciphers",
                "TLS_AES_256_GCM_SHA384,TLS_AES_128_GCM_SHA256"))))
                .isNotInstanceOf(AssertionError.class)
                .hasStackTraceContaining("spring.ssl.bundle.pem.orderhub-server.options.ciphers must be TLS_AES_256_GCM_SHA384")
                .hasStackTraceContaining("has TLS_AES_128_GCM_SHA256, TLS_AES_256_GCM_SHA384");
    }

    /**
     * Why: the certificate is part of the profile, and one with another key makes every handshake fail later, in the
     * probes, where nobody sees the reason.
     * Covers: a valid certificate of the right authority and name whose key is RSA.
     * Prevents: a listener that authenticates outside the profile, and a replica that starts and never becomes ready.
     */
    @Test
    void refusesAListenerCertificateWhoseKeyIsNotP384() throws Exception {
        var material = SyntheticTlsMaterial.generateWithRsaKey(
                directory, "Key Kind CA", RetainedHttpsTransportTest.SERVICE_IDENTITY);

        assertThatThrownBy(() -> start(withMaterial(material, Map.of())))
                .isNotInstanceOf(AssertionError.class)
                .hasStackTraceContaining(
                        "spring.ssl.bundle.pem.orderhub-server.keystore.certificate must have an ECDSA P-384 key")
                .hasStackTraceContaining("has RSA");
    }

    /**
     * Why: a database connection that does not verify the server certificate and name, or that does not bind the login
     * to the channel, can be intercepted.
     * Covers: a URL without the settings, whose password must not reach the message.
     * Prevents: starting against an unauthenticated database, and a credential in the startup log.
     */
    @Test
    void refusesADatabaseUrlWithoutFullVerificationAndChannelBinding(CapturedOutput output) throws Exception {
        var material = SyntheticTlsMaterial.generate(
                directory, "Database CA", RetainedHttpsTransportTest.SERVICE_IDENTITY);

        assertThatThrownBy(() -> start(withMaterial(material, Map.of(
                "spring.datasource.url", "jdbc:postgresql://db-user:db-secret@127.0.0.1:1/unreachable"))))
                .isNotInstanceOf(AssertionError.class)
                .hasStackTraceContaining("spring.datasource.url must set sslmode=verify-full")
                .hasStackTraceContaining("spring.datasource.url must set channelBinding=require")
                .satisfies(failure -> assertThat(stackTrace(failure)).doesNotContain("db-secret").doesNotContain("db-user"));

        assertThat(output.getAll()).doesNotContain("db-secret").doesNotContain("db-user");
    }

    private static Map<String, Object> withMaterial(SyntheticTlsMaterial material, Map<String, Object> overrides) {
        var all = new HashMap<String, Object>(Map.of(
                "spring.ssl.bundle.pem.orderhub-server.keystore.certificate",
                material.serverCertificate().toUri().toString(),
                "spring.ssl.bundle.pem.orderhub-server.keystore.private-key",
                material.serverPrivateKey().toUri().toString()));
        all.putAll(overrides);
        return all;
    }

    private static void start(Map<String, Object> overrides) {
        var properties = new HashMap<String, Object>(Map.of(
                "server.port", "0",
                "orderhub.security.jwt.token-profile", "GENERIC",
                "orderhub.security.jwt.algorithms", "RS256",
                "orderhub.security.jwt.issuer", "https://issuer.example.test",
                "orderhub.security.jwt.audience", "orderhub-api",
                "orderhub.security.jwt.jwk-set-uri", "http://127.0.0.1:1/unused",
                "spring.datasource.url", PROFILE_URL));
        properties.putAll(overrides);

        // Command-line arguments outrank profile files, mirroring how the
        // deployment environment would override the committed mount paths.
        var arguments = properties.entrySet().stream()
                .map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);

        var context = new SpringApplicationBuilder(OrderHubApplication.class)
                .profiles("retained")
                .run(arguments);
        context.close();
        throw new AssertionError("Retained context started without usable TLS material");
    }

    private static String stackTrace(Throwable failure) {
        var writer = new StringWriter();
        failure.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }
}
