package io.github.piresrenan.orderhub.security.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The transport profile the retained deployment must run with: TLS 1.3, one cipher suite and post-quantum hybrid key
 * exchange for the server, for the clients of the JVM and for the database connection.
 */
class TlsProfileGuardTest {

    private static final String DATABASE = "jdbc:postgresql://db-user:db-secret@database.internal:5432/orderhub"
            + "?sslmode=verify-full&channelBinding=require&sslrootcert=/etc/orderhub/database-ca/ca.crt";

    private static TlsProfileGuard.Jvm compliantJvm() {
        return jvm(
                List.of("TLSv1.3"),
                List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"),
                List.of("SecP384r1MLKEM1024"));
    }

    private static TlsProfileGuard.Connector compliantConnector() {
        return connector(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"));
    }

    /** The given settings, with the signature of the profile. */
    private static TlsProfileGuard.Jvm jvm(List<String> clientProtocols, List<String> clientCipherSuites,
            List<String> serverCipherSuites, List<String> namedGroups) {
        return new TlsProfileGuard.Jvm(clientProtocols, clientCipherSuites, serverCipherSuites, namedGroups,
                List.of("ecdsa_secp384r1_sha384"), List.of("ecdsa_secp384r1_sha384"));
    }

    /** The given settings, with a certificate of the profile. */
    private static TlsProfileGuard.Connector connector(List<String> protocols, List<String> cipherSuites) {
        return new TlsProfileGuard.Connector("https", protocols, cipherSuites, List.of("EC P-384"));
    }

    @Test
    void theProfileItselfIsAccepted() {
        // Why: a guard that refuses the profile it enforces would stop every deployment.
        // Covers: the effective values the image and the retained properties set, and a safe database URL.
        // Prevents: a guard that cannot be satisfied.
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(compliantConnector()), DATABASE))
                .isEmpty();
        var both = jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("MLKEM1024", "SecP384r1MLKEM1024"));
        assertThat(TlsProfileGuard.violations(both, List.of(compliantConnector()), DATABASE)).isEmpty();
    }

    @Test
    void aGroupOutsideTheProfileIsRefusedWithTheKeyAndTheExpectedValue() {
        // Why: the default groups of the JDK include classical x25519 and the 768-bit hybrid.
        // Covers: the JDK defaults, a classical group on its own, one added to those of the profile, and an empty list.
        // Prevents: a deployment that silently negotiates a key exchange outside the profile.
        var defaults = jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"),
                List.of("X25519MLKEM768", "x25519", "secp256r1", "secp384r1"));
        assertThat(TlsProfileGuard.violations(defaults, List.of(), DATABASE))
                .singleElement().asString()
                .contains("jdk.tls.namedGroups")
                .contains("MLKEM1024, SecP384r1MLKEM1024");
        var classical = jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("x25519"));
        assertThat(TlsProfileGuard.violations(classical, List.of(), DATABASE)).hasSize(1);
        var added = jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("SecP384r1MLKEM1024", "x25519"));
        assertThat(TlsProfileGuard.violations(added, List.of(), DATABASE)).hasSize(1);
        var none = jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of());
        assertThat(TlsProfileGuard.violations(none, List.of(), DATABASE)).hasSize(1);
    }

    @Test
    void aProtocolOrCipherOutsideTheProfileIsRefusedForTheClientsAndTheServerOfTheJvm() {
        // Why: TLS 1.2 and AES-128 must be refused on every path, not on the listener alone.
        // Covers: each of the four JVM settings, one at a time.
        // Prevents: a downgrade through an outbound connection or through the JVM server defaults.
        var protocol = jvm(List.of("TLSv1.3", "TLSv1.2"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("SecP384r1MLKEM1024"));
        assertThat(TlsProfileGuard.violations(protocol, List.of(), DATABASE))
                .singleElement().asString().contains("jdk.tls.client.protocols").contains("TLSv1.3");
        var client = jvm(List.of("TLSv1.3"),
                List.of("TLS_AES_256_GCM_SHA384", "TLS_AES_128_GCM_SHA256"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("SecP384r1MLKEM1024"));
        assertThat(TlsProfileGuard.violations(client, List.of(), DATABASE))
                .singleElement().asString().contains("jdk.tls.client.cipherSuites").contains("TLS_AES_256_GCM_SHA384");
        var server = jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_128_GCM_SHA256"), List.of("SecP384r1MLKEM1024"));
        assertThat(TlsProfileGuard.violations(server, List.of(), DATABASE))
                .singleElement().asString().contains("jdk.tls.server.cipherSuites");
    }

    @Test
    void aSignatureOutsideTheProfileIsRefusedForTheClientsAndTheServerOfTheJvm() {
        // Why: the authority and the name of a certificate are verified by default; the kind of its key is not.
        // Covers: the defaults of the JDK, which set nothing, and an RSA signature added, in each direction.
        // Prevents: a connection authenticated by an RSA or P-256 certificate without anyone noticing.
        var tls13 = List.of("TLSv1.3");
        var suite = List.of("TLS_AES_256_GCM_SHA384");
        var group = List.of("SecP384r1MLKEM1024");
        var profile = List.of("ecdsa_secp384r1_sha384");
        for (var outside : List.of(List.<String>of(), List.of("ecdsa_secp384r1_sha384", "rsa_pss_rsae_sha256"))) {
            assertThat(TlsProfileGuard.violations(
                    new TlsProfileGuard.Jvm(tls13, suite, suite, group, outside, profile), List.of(), DATABASE))
                    .singleElement().asString()
                    .contains("jdk.tls.client.SignatureSchemes must be ecdsa_secp384r1_sha384");
            assertThat(TlsProfileGuard.violations(
                    new TlsProfileGuard.Jvm(tls13, suite, suite, group, profile, outside), List.of(), DATABASE))
                    .singleElement().asString()
                    .contains("jdk.tls.server.SignatureSchemes must be ecdsa_secp384r1_sha384");
        }
    }

    @Test
    void aListenerCertificateWithAnotherKindOfKeyIsRefused() throws Exception {
        // Why: the message must say what the certificate has, because the file itself is a valid one.
        // Covers: how each kind of key is described, a listener with an RSA key, with one key of each kind, and with
        // nothing readable.
        // Prevents: P-256 taken for P-384, and a guard that passes when it reads nothing.
        var elliptic = KeyPairGenerator.getInstance("EC");
        elliptic.initialize(new ECGenParameterSpec("secp384r1"));
        assertThat(TlsProfileGuard.keyOf(elliptic.generateKeyPair().getPublic())).isEqualTo("EC P-384");
        elliptic.initialize(new ECGenParameterSpec("secp256r1"));
        assertThat(TlsProfileGuard.keyOf(elliptic.generateKeyPair().getPublic())).isEqualTo("EC of 256 bits");
        var rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        assertThat(TlsProfileGuard.keyOf(rsa.generateKeyPair().getPublic())).isEqualTo("RSA");

        for (var keys : List.of(List.of("RSA"), List.of("EC P-384", "RSA"), List.<String>of())) {
            var listener = new TlsProfileGuard.Connector("https", List.of("TLSv1.3"),
                    List.of("TLS_AES_256_GCM_SHA384"), keys);
            assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(listener), DATABASE))
                    .singleElement().asString()
                    .contains("spring.ssl.bundle.pem.orderhub-server.keystore.certificate must have an ECDSA P-384 key");
        }
    }

    @Test
    void aConnectorThatNegotiatesAnotherProtocolOrCipherIsRefused() {
        // Why: the listener is what the callers reach; its effective settings are what counts.
        // Covers: TLS 1.2 enabled, an AES-128 suite enabled, and nothing readable.
        // Prevents: a Tomcat configured wider than the profile, and a guard that passes when it reads nothing.
        var tls12 = connector(List.of("TLSv1.3", "TLSv1.2"),
                List.of("TLS_AES_256_GCM_SHA384"));
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(tls12), DATABASE))
                .singleElement().asString()
                .contains("spring.ssl.bundle.pem.orderhub-server.options.enabled-protocols").contains("TLSv1.3");
        var aes128 = connector(List.of("TLSv1.3"),
                List.of("TLS_AES_256_GCM_SHA384", "TLS_AES_128_GCM_SHA256"));
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(aes128), DATABASE))
                .singleElement().asString()
                .contains("spring.ssl.bundle.pem.orderhub-server.options.ciphers").contains("TLS_AES_256_GCM_SHA384");
        var unread = connector(List.of(), List.of());
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(unread), DATABASE)).hasSize(2);
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(), DATABASE)).isEmpty();
    }

    @Test
    void aDatabaseUrlWithoutFullVerificationOrChannelBindingIsRefused() {
        // Why: a database connection that does not verify the server name or bind the login to the channel can be
        // intercepted.
        // Covers: no parameters, a weaker mode, a weaker binding, the last value winning, no authority or an empty
        // one, and a safe URL.
        // Prevents: starting against a database that is not authenticated by its certificate.
        var base = "jdbc:postgresql://database.internal:5432/orderhub";
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(), base)).hasSize(3);
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(),
                base + "?sslmode=require&channelBinding=require&sslrootcert=/ca.crt"))
                .singleElement().asString().contains("sslmode=verify-full");
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(),
                base + "?sslmode=verify-full&channelBinding=prefer&sslrootcert=/ca.crt"))
                .singleElement().asString().contains("channelBinding=require");
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(),
                base + "?sslmode=verify-full&sslmode=disable&channelBinding=require&sslrootcert=/ca.crt")).hasSize(1);
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(),
                base + "?sslrootcert=/ca.crt&channelBinding=require&sslmode=verify-full")).isEmpty();
        for (var authority : List.of("", "&sslrootcert=", "&sslrootcert= ")) {
            assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(),
                    base + "?sslmode=verify-full&channelBinding=require" + authority))
                    .singleElement().asString().contains("spring.datasource.url must set sslrootcert");
        }
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(), null)).hasSize(3);
    }

    @Test
    void aDatabaseUrlThatReplacesTheVerificationOfTheDriverIsRefused() {
        // Why: verify-full means nothing when the URL also names a factory that accepts every certificate.
        // Covers: each driver parameter that replaces the verification, next to an otherwise safe URL.
        // Prevents: a deployment that reads as verified and is not.
        for (var parameter : List.of("sslfactory", "sslfactoryarg", "sslhostnameverifier")) {
            assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(),
                    DATABASE + "&" + parameter + "=org.postgresql.ssl.NonValidatingFactory"))
                    .as(parameter).singleElement().asString().contains("must not set " + parameter)
                    .doesNotContain("NonValidatingFactory");
        }
    }

    @Test
    void theMessageNeverCarriesTheUrlOrTheCredential() {
        // Why: the message goes to the log of every replica.
        // Covers: a URL with a user, a password and a host, refused for both settings.
        // Prevents: a credential in a startup log.
        var url = "jdbc:postgresql://db-user:db-secret@database.internal:5432/orderhub?password=db-secret";
        assertThatThrownBy(() -> TlsProfileGuard.require(compliantJvm(), List.of(), url))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sslmode=verify-full")
                .hasMessageContaining("channelBinding=require")
                .satisfies(failure -> assertThat(failure.getMessage())
                        .doesNotContain("db-secret").doesNotContain("db-user").doesNotContain("database.internal"));
    }

    @Test
    void theTestJvmRunsTheProfile() throws Exception {
        // Why: the tests must exercise the profile the image ships, not the JDK defaults.
        // Covers: the effective JSSE parameters of the JVM running this test.
        // Prevents: tests that pass while the profile is not applied.
        assertThat(TlsProfileGuard.violations(TlsProfileGuard.Jvm.effective(), List.of(), DATABASE))
                .isEmpty();
    }
}
