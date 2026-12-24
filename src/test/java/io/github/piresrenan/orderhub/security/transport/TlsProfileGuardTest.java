package io.github.piresrenan.orderhub.security.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The transport profile the retained deployment must run with: TLS 1.3, one cipher suite and post-quantum hybrid key
 * exchange for the server, for the clients of the JVM and for the database connection.
 */
class TlsProfileGuardTest {

    private static final String DATABASE = "jdbc:postgresql://db-user:db-secret@database.internal:5432/orderhub"
            + "?sslmode=verify-full&channelBinding=require&sslrootcert=/etc/orderhub/database-ca/ca.crt";

    private static TlsProfileGuard.Jvm compliantJvm() {
        return new TlsProfileGuard.Jvm(
                List.of("TLSv1.3"),
                List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"),
                List.of("SecP384r1MLKEM1024"));
    }

    private static TlsProfileGuard.Connector compliantConnector() {
        return new TlsProfileGuard.Connector("https", List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"));
    }

    @Test
    void theProfileItselfIsAccepted() {
        // Why: a guard that refuses the profile it enforces would stop every deployment.
        // Covers: the effective values the image and the retained properties set, and a safe database URL.
        // Prevents: a guard that cannot be satisfied.
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(compliantConnector()), Set.of(), DATABASE))
                .isEmpty();
        var both = new TlsProfileGuard.Jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("MLKEM1024", "SecP384r1MLKEM1024"));
        assertThat(TlsProfileGuard.violations(both, List.of(compliantConnector()), Set.of(), DATABASE)).isEmpty();
    }

    @Test
    void aGroupOutsideTheProfileIsRefusedWithTheKeyAndTheExpectedValue() {
        // Why: the default groups of the JDK include classical x25519 and the 768-bit hybrid.
        // Covers: the JDK defaults, a classical group on its own, and an empty list.
        // Prevents: a deployment that silently negotiates a key exchange outside the profile.
        var defaults = new TlsProfileGuard.Jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"),
                List.of("X25519MLKEM768", "x25519", "secp256r1", "secp384r1"));
        assertThat(TlsProfileGuard.violations(defaults, List.of(), Set.of(), DATABASE))
                .singleElement().asString()
                .contains("jdk.tls.namedGroups")
                .contains("MLKEM1024, SecP384r1MLKEM1024");
        var classical = new TlsProfileGuard.Jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("x25519"));
        assertThat(TlsProfileGuard.violations(classical, List.of(), Set.of(), DATABASE)).hasSize(1);
        var none = new TlsProfileGuard.Jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of());
        assertThat(TlsProfileGuard.violations(none, List.of(), Set.of(), DATABASE)).hasSize(1);
    }

    @Test
    void theAllowedGroupsWidenOnlyTheGroups() {
        // Why: an outside issuer may need a group of its own, chosen by whoever operates the deployment.
        // Covers: an extra group allowed, and the protocol and the cipher still refused with it.
        // Prevents: an escape hatch that also opens TLS 1.2 or another cipher.
        var extended = new TlsProfileGuard.Jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("SecP384r1MLKEM1024", "secp384r1"));
        assertThat(TlsProfileGuard.violations(extended, List.of(), Set.of(), DATABASE)).hasSize(1);
        assertThat(TlsProfileGuard.violations(extended, List.of(), Set.of("secp384r1"), DATABASE)).isEmpty();
        var wideProtocol = new TlsProfileGuard.Jvm(List.of("TLSv1.3", "TLSv1.2"), List.of("TLS_AES_128_GCM_SHA256"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("secp384r1"));
        assertThat(TlsProfileGuard.violations(wideProtocol, List.of(), Set.of("secp384r1"), DATABASE))
                .hasSize(2);
    }

    @Test
    void aProtocolOrCipherOutsideTheProfileIsRefusedForTheClientsAndTheServerOfTheJvm() {
        // Why: TLS 1.2 and AES-128 must be refused on every path, not on the listener alone.
        // Covers: each of the four JVM settings, one at a time.
        // Prevents: a downgrade through an outbound connection or through the JVM server defaults.
        var protocol = new TlsProfileGuard.Jvm(List.of("TLSv1.3", "TLSv1.2"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("SecP384r1MLKEM1024"));
        assertThat(TlsProfileGuard.violations(protocol, List.of(), Set.of(), DATABASE))
                .singleElement().asString().contains("jdk.tls.client.protocols").contains("TLSv1.3");
        var client = new TlsProfileGuard.Jvm(List.of("TLSv1.3"),
                List.of("TLS_AES_256_GCM_SHA384", "TLS_AES_128_GCM_SHA256"),
                List.of("TLS_AES_256_GCM_SHA384"), List.of("SecP384r1MLKEM1024"));
        assertThat(TlsProfileGuard.violations(client, List.of(), Set.of(), DATABASE))
                .singleElement().asString().contains("jdk.tls.client.cipherSuites").contains("TLS_AES_256_GCM_SHA384");
        var server = new TlsProfileGuard.Jvm(List.of("TLSv1.3"), List.of("TLS_AES_256_GCM_SHA384"),
                List.of("TLS_AES_128_GCM_SHA256"), List.of("SecP384r1MLKEM1024"));
        assertThat(TlsProfileGuard.violations(server, List.of(), Set.of(), DATABASE))
                .singleElement().asString().contains("jdk.tls.server.cipherSuites");
    }

    @Test
    void aConnectorThatNegotiatesAnotherProtocolOrCipherIsRefused() {
        // Why: the listener is what the callers reach; its effective settings are what counts.
        // Covers: TLS 1.2 enabled, an AES-128 suite enabled, and nothing readable.
        // Prevents: a Tomcat configured wider than the profile, and a guard that passes when it reads nothing.
        var tls12 = new TlsProfileGuard.Connector("https", List.of("TLSv1.3", "TLSv1.2"),
                List.of("TLS_AES_256_GCM_SHA384"));
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(tls12), Set.of(), DATABASE))
                .singleElement().asString()
                .contains("spring.ssl.bundle.pem.orderhub-server.options.enabled-protocols").contains("TLSv1.3");
        var aes128 = new TlsProfileGuard.Connector("https", List.of("TLSv1.3"),
                List.of("TLS_AES_256_GCM_SHA384", "TLS_AES_128_GCM_SHA256"));
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(aes128), Set.of(), DATABASE))
                .singleElement().asString()
                .contains("spring.ssl.bundle.pem.orderhub-server.options.ciphers").contains("TLS_AES_256_GCM_SHA384");
        var unread = new TlsProfileGuard.Connector("https", List.of(), List.of());
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(unread), Set.of(), DATABASE)).hasSize(2);
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(), Set.of(), DATABASE)).isEmpty();
    }

    @Test
    void aDatabaseUrlWithoutFullVerificationOrChannelBindingIsRefused() {
        // Why: a database connection that does not verify the server name or bind the login to the channel can be
        // intercepted.
        // Covers: no parameters, a weaker mode, a weaker binding, the last value winning, and a safe URL.
        // Prevents: starting against a database that is not authenticated by its certificate.
        var base = "jdbc:postgresql://database.internal:5432/orderhub";
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(), Set.of(), base)).hasSize(2);
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(), Set.of(),
                base + "?sslmode=require&channelBinding=require"))
                .singleElement().asString().contains("sslmode=verify-full");
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(), Set.of(),
                base + "?sslmode=verify-full&channelBinding=prefer"))
                .singleElement().asString().contains("channelBinding=require");
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(), Set.of(),
                base + "?sslmode=verify-full&sslmode=disable&channelBinding=require")).hasSize(1);
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(), Set.of(),
                base + "?channelBinding=require&sslmode=verify-full")).isEmpty();
        assertThat(TlsProfileGuard.violations(compliantJvm(), List.of(), Set.of(), null)).hasSize(2);
    }

    @Test
    void theMessageNeverCarriesTheUrlOrTheCredential() {
        // Why: the message goes to the log of every replica.
        // Covers: a URL with a user, a password and a host, refused for both settings.
        // Prevents: a credential in a startup log.
        var url = "jdbc:postgresql://db-user:db-secret@database.internal:5432/orderhub?password=db-secret";
        assertThatThrownBy(() -> TlsProfileGuard.require(compliantJvm(), List.of(), Set.of(), url))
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
        assertThat(TlsProfileGuard.violations(TlsProfileGuard.Jvm.effective(), List.of(), Set.of(), DATABASE))
                .isEmpty();
    }
}
