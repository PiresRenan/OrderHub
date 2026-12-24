package io.github.piresrenan.orderhub.security.transport;

import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.EllipticCurve;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;

import org.springframework.core.env.Environment;

/**
 * The transport profile of the retained deployment: TLS 1.3, the cipher suite {@code TLS_AES_256_GCM_SHA384}, a
 * post-quantum key exchange and ECDSA P-384 certificates, for the listener, for the connections the JVM opens (key
 * retrieval, database) and for the database URL itself.
 *
 * <p>The guard reads what is in effect, not what somebody wrote: the parameters of the default JSSE context of the
 * running JVM, and the protocols, the cipher suites and the certificate the listener ended up with. A message names the
 * setting and the value it must have; it never carries a URL or a credential.</p>
 */
public final class TlsProfileGuard {

    /** The only protocol. */
    public static final String PROTOCOL = "TLSv1.3";

    /** The only cipher suite. */
    public static final String CIPHER_SUITE = "TLS_AES_256_GCM_SHA384";

    /** The named groups of the profile: the pure and the hybrid ML-KEM-1024 key exchange. */
    public static final List<String> GROUPS = List.of("MLKEM1024", "SecP384r1MLKEM1024");

    /** The only signature a peer may use, for the handshake and for every certificate below the trusted authority. */
    public static final String SIGNATURE = "ecdsa_secp384r1_sha384";

    /** How {@link #keyOf} describes the only key a certificate of the listener may have. */
    static final String CERTIFICATE_KEY = "EC P-384";

    static final String LISTENER_CERTIFICATE_KEY = "spring.ssl.bundle.pem.orderhub-server.keystore.certificate";
    static final String LISTENER_PROTOCOLS_KEY = "spring.ssl.bundle.pem.orderhub-server.options.enabled-protocols";
    static final String LISTENER_CIPHERS_KEY = "spring.ssl.bundle.pem.orderhub-server.options.ciphers";

    private static final String SSL_MODE = "verify-full";
    private static final String CHANNEL_BINDING = "require";
    /** Parameters of the driver that replace the verification {@code verify-full} promises. */
    private static final List<String> VERIFICATION_REPLACEMENTS =
            List.of("sslfactory", "sslfactoryarg", "sslhostnameverifier");
    private static final EllipticCurve P384 = p384();

    private TlsProfileGuard() {
    }

    /**
     * Effective JSSE settings of the JVM.
     *
     * @param clientProtocols protocols a client of this JVM offers ({@code jdk.tls.client.protocols})
     * @param clientCipherSuites cipher suites a client of this JVM offers ({@code jdk.tls.client.cipherSuites})
     * @param serverCipherSuites cipher suites a server of this JVM enables ({@code jdk.tls.server.cipherSuites})
     * @param namedGroups key exchange groups of this JVM ({@code jdk.tls.namedGroups})
     * @param clientSignatures signatures a client of this JVM accepts ({@code jdk.tls.client.SignatureSchemes});
     *     empty when the defaults of the JDK apply
     * @param serverSignatures signatures a server of this JVM uses ({@code jdk.tls.server.SignatureSchemes}); empty
     *     when the defaults of the JDK apply
     */
    public record Jvm(List<String> clientProtocols, List<String> clientCipherSuites, List<String> serverCipherSuites,
            List<String> namedGroups, List<String> clientSignatures, List<String> serverSignatures) {

        /**
         * Reads the settings the running JVM would use for a new connection.
         *
         * @return the effective settings
         * @throws Exception when the default TLS context is unavailable
         */
        public static Jvm effective() throws Exception {
            var context = SSLContext.getDefault();
            var client = context.getDefaultSSLParameters();
            List<String> server;
            List<String> serverSignatures;
            try (var socket = (SSLServerSocket) context.getServerSocketFactory().createServerSocket()) {
                server = list(socket.getEnabledCipherSuites());
                serverSignatures = list(socket.getSSLParameters().getSignatureSchemes());
            }
            return new Jvm(list(client.getProtocols()), list(client.getCipherSuites()), server,
                    list(client.getNamedGroups()), list(client.getSignatureSchemes()), serverSignatures);
        }

        private static List<String> list(String[] values) {
            return values == null ? List.of() : Arrays.asList(values);
        }
    }

    /**
     * Effective settings of one TLS listener configuration.
     *
     * @param name name of the listener configuration
     * @param protocols protocols the listener enables
     * @param cipherSuites cipher suites the listener enables
     * @param certificateKeys the kind of key of each certificate the listener shows, as {@link #keyOf} describes it
     */
    public record Connector(String name, List<String> protocols, List<String> cipherSuites,
            List<String> certificateKeys) {
    }

    /**
     * Lists what is outside the profile.
     *
     * @param jvm the JVM settings
     * @param connectors the listener settings
     * @param databaseUrl the JDBC URL of the application, or {@code null}
     * @return one message per violation, empty when everything is within the profile
     */
    public static List<String> violations(Jvm jvm, List<Connector> connectors, String databaseUrl) {
        var found = new ArrayList<String>();
        if (!sameSet(jvm.clientProtocols(), PROTOCOL)) {
            found.add("jdk.tls.client.protocols must be " + PROTOCOL + " (found " + show(jvm.clientProtocols()) + ")");
        }
        if (!sameSet(jvm.clientCipherSuites(), CIPHER_SUITE)) {
            found.add("jdk.tls.client.cipherSuites must be " + CIPHER_SUITE
                    + " (found " + show(jvm.clientCipherSuites()) + ")");
        }
        if (!sameSet(jvm.serverCipherSuites(), CIPHER_SUITE)) {
            found.add("jdk.tls.server.cipherSuites must be " + CIPHER_SUITE
                    + " (found " + show(jvm.serverCipherSuites()) + ")");
        }
        var outside = jvm.namedGroups().stream()
                .filter(group -> GROUPS.stream().noneMatch(group::equalsIgnoreCase)).toList();
        if (jvm.namedGroups().isEmpty() || !outside.isEmpty()) {
            found.add("jdk.tls.namedGroups must enable only " + String.join(", ", GROUPS)
                    + " (found " + show(jvm.namedGroups()) + ")");
        }
        if (!sameSet(jvm.clientSignatures(), SIGNATURE)) {
            found.add("jdk.tls.client.SignatureSchemes must be " + SIGNATURE
                    + " (found " + show(jvm.clientSignatures()) + ")");
        }
        if (!sameSet(jvm.serverSignatures(), SIGNATURE)) {
            found.add("jdk.tls.server.SignatureSchemes must be " + SIGNATURE
                    + " (found " + show(jvm.serverSignatures()) + ")");
        }
        for (var connector : connectors) {
            if (!sameSet(connector.protocols(), PROTOCOL)) {
                found.add(LISTENER_PROTOCOLS_KEY + " must be " + PROTOCOL
                        + " (listener " + connector.name() + " has " + show(connector.protocols()) + ")");
            }
            if (!sameSet(connector.cipherSuites(), CIPHER_SUITE)) {
                found.add(LISTENER_CIPHERS_KEY + " must be " + CIPHER_SUITE
                        + " (listener " + connector.name() + " has " + show(connector.cipherSuites()) + ")");
            }
            if (!sameSet(connector.certificateKeys(), CERTIFICATE_KEY)) {
                found.add(LISTENER_CERTIFICATE_KEY + " must have an ECDSA P-384 key"
                        + " (listener " + connector.name() + " has " + show(connector.certificateKeys()) + ")");
            }
        }
        if (!SSL_MODE.equals(parameter(databaseUrl, "sslmode"))) {
            found.add("spring.datasource.url must set sslmode=" + SSL_MODE);
        }
        if (!CHANNEL_BINDING.equals(parameter(databaseUrl, "channelBinding"))) {
            found.add("spring.datasource.url must set channelBinding=" + CHANNEL_BINDING);
        }
        var authority = parameter(databaseUrl, "sslrootcert");
        if (authority == null || authority.isBlank()) {
            found.add("spring.datasource.url must set sslrootcert to the certificate of the authority of the database");
        }
        VERIFICATION_REPLACEMENTS.stream().filter(name -> parameter(databaseUrl, name) != null)
                .forEach(name -> found.add("spring.datasource.url must not set " + name));
        return found;
    }

    /**
     * Fails when anything is outside the profile.
     *
     * @param jvm the JVM settings
     * @param connectors the listener settings
     * @param databaseUrl the JDBC URL of the application
     * @throws ProfileNotMetException with every violation, each naming the setting and its expected value
     */
    public static void require(Jvm jvm, List<Connector> connectors, String databaseUrl) {
        var found = violations(jvm, connectors, databaseUrl);
        if (!found.isEmpty()) {
            throw new ProfileNotMetException("The transport profile of the retained deployment is not met: "
                    + String.join("; ", found) + ".");
        }
    }

    /**
     * Fails when a process that opens no listener is outside the profile: its JVM or the database URL it will use.
     *
     * @param environment where the process reads its database URL
     * @throws ProfileNotMetException with every violation, each naming the setting and its expected value
     */
    public static void requireWithoutListener(Environment environment) {
        require(TlsProfileConfiguration.jvm(), List.of(), environment.getProperty("spring.datasource.url"));
    }

    /** The profile is not met. The message names settings and expected values, never a URL or a credential. */
    public static final class ProfileNotMetException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        private ProfileNotMetException(String message) {
            super(message);
        }
    }

    /**
     * Describes the kind of a public key, for comparison with the profile and for the messages.
     *
     * @param key public key of a certificate
     * @return {@code EC P-384} for the one the profile accepts; otherwise the algorithm, with the size of the curve
     */
    static String keyOf(PublicKey key) {
        if (!(key instanceof ECPublicKey elliptic)) {
            return key.getAlgorithm();
        }
        var curve = elliptic.getParams().getCurve();
        return curve.equals(P384) ? CERTIFICATE_KEY : "EC of " + curve.getField().getFieldSize() + " bits";
    }

    private static EllipticCurve p384() {
        try {
            var parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp384r1"));
            return parameters.getParameterSpec(ECParameterSpec.class).getCurve();
        } catch (GeneralSecurityException missing) {
            throw new IllegalStateException("The JVM does not offer the P-384 curve", missing);
        }
    }

    private static boolean sameSet(Collection<String> actual, String expected) {
        return !actual.isEmpty() && actual.stream().allMatch(expected::equals);
    }

    private static String show(Collection<String> values) {
        return values.isEmpty() ? "none" : String.join(", ", new TreeSet<>(values));
    }

    /** The last value of a query parameter of the URL, or {@code null}; the rest of the URL is never looked at. */
    private static String parameter(String url, String name) {
        if (url == null) {
            return null;
        }
        var start = url.indexOf('?');
        if (start < 0) {
            return null;
        }
        String value = null;
        for (var pair : url.substring(start + 1).split("&")) {
            var separator = pair.indexOf('=');
            if (separator > 0 && pair.substring(0, separator).equals(name)) {
                value = pair.substring(separator + 1);
            }
        }
        return value;
    }
}
