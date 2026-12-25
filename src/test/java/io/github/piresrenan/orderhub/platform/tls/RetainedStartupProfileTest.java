package io.github.piresrenan.orderhub.platform.tls;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.piresrenan.orderhub.OrderHubApplication;

/**
 * Why: the transport profile is applied by the entry point of the image; an application that starts without it would
 * negotiate whatever the JDK defaults allow.
 * Scenario: the real entry point launched in a separate JVM with the retained profile, with and without the
 * {@code -D} properties of the {@code ENTRYPOINT} of the image.
 * Covers: no properties at all, the properties with a database URL that does not verify the server, a listener
 * certificate that does not exist and a setting refused before logging is configured.
 * Prevents: a retained replica that starts outside the profile, a refusal without its reason, and a credential in it.
 */
class RetainedStartupProfileTest {

    private static final String PASSWORD = "synthetic-startup-secret-3d1c";

    @Test
    void theRetainedApplicationDoesNotStartWithoutThePropertiesOfTheEntryPoint() throws Exception {
        var result = launch(List.of(), PASSWORD,
                "?sslmode=verify-full&channelBinding=require&sslrootcert=/unreachable/ca.crt");

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.output())
                .contains("jdk.tls.namedGroups must enable only MLKEM1024, SecP384r1MLKEM1024")
                .contains("jdk.tls.client.protocols must be TLSv1.3")
                .contains("jdk.tls.client.cipherSuites must be TLS_AES_256_GCM_SHA384")
                .contains("jdk.tls.server.cipherSuites must be TLS_AES_256_GCM_SHA384")
                .contains("jdk.tls.client.SignatureSchemes must be ecdsa_secp384r1_sha384")
                .contains("jdk.tls.server.SignatureSchemes must be ecdsa_secp384r1_sha384")
                .doesNotContain(PASSWORD);
    }

    @Test
    void theRetainedApplicationDoesNotStartWithADatabaseThatIsNotVerified() throws Exception {
        var result = launch(entryPointProperties(), PASSWORD, "");

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.output())
                .contains("spring.datasource.url must set sslmode=verify-full")
                .contains("spring.datasource.url must set channelBinding=require")
                .contains("spring.datasource.url must set sslrootcert")
                .doesNotContain(PASSWORD)
                .doesNotContain("jdk.tls.");
    }

    @Test
    void theRefusalForAnAbsentCertificateNamesTheFile(@TempDir Path directory) throws Exception {
        var result = launch(entryPointProperties(), PASSWORD,
                "?sslmode=verify-full&channelBinding=require&sslrootcert=/unreachable/ca.crt",
                Map.of(), "--spring.ssl.bundle.pem.orderhub-server.keystore.certificate="
                        + directory.resolve("absent-tls.crt").toUri());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.output()).contains("absent-tls.crt").doesNotContain(PASSWORD);
    }

    @Test
    void theRefusalOfASettingReadBeforeLoggingNamesTheSetting() throws Exception {
        var result = launch(entryPointProperties(), PASSWORD, "",
                Map.of("ORDERHUB_OTLP_ENDPOINT", "http://collector.example.test:4318"));

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.output())
                .contains("APPLICATION FAILED TO START")
                .contains("ORDERHUB_OTLP_ENDPOINT may use http only on a loopback address")
                .doesNotContain(PASSWORD);
    }

    /** The {@code -D} properties between {@code java} and {@code -jar} in the {@code ENTRYPOINT} of the image. */
    static List<String> entryPointProperties() throws IOException {
        var line = Files.readAllLines(Path.of("Dockerfile")).stream()
                .filter(candidate -> candidate.startsWith("ENTRYPOINT")).findFirst().orElseThrow();
        var properties = new ArrayList<String>();
        var matcher = Pattern.compile("\"(-D[^\"]+)\"").matcher(line);
        while (matcher.find()) {
            properties.add(matcher.group(1));
        }
        assertThat(properties).isNotEmpty();
        return properties;
    }

    private static Result launch(List<String> jvmProperties, String password, String query) throws Exception {
        return launch(jvmProperties, password, query, Map.of());
    }

    private static Result launch(List<String> jvmProperties, String password, String query,
            Map<String, String> environment, String... arguments) throws Exception {
        var command = new ArrayList<String>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        command.addAll(jvmProperties);
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), OrderHubApplication.class.getName(),
                "--spring.profiles.active=retained", "--server.port=0",
                "--orderhub.security.jwt.token-profile=GENERIC",
                "--orderhub.security.jwt.algorithms=RS256",
                "--orderhub.security.jwt.issuer=https://issuer.example.test",
                "--orderhub.security.jwt.audience=orderhub-api",
                "--orderhub.security.jwt.jwk-set-uri=http://127.0.0.1:1/unused",
                "--spring.datasource.url=jdbc:postgresql://orderhub_app:" + password
                        + "@127.0.0.1:1/unreachable" + query));
        command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().putAll(environment);
        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(120, TimeUnit.SECONDS)).as("application process terminated").isTrue();
        return new Result(process.exitValue(), output);
    }

    private record Result(int exitCode, String output) {
    }
}
