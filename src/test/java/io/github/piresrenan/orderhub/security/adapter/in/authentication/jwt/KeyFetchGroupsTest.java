package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.List;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.util.FileSystemUtils;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.source.JWKSetUnavailableException;

import io.github.piresrenan.orderhub.platform.tls.SyntheticTlsMaterial;
import io.github.piresrenan.orderhub.security.support.MlDsaTestSupport;

/**
 * Why: the profile covers every connection of the application, and the retrieval of the public keys has its own client.
 * Covers: two key endpoints with the same certificate, one that offers only x25519 and one that offers the group of the
 * profile, and a third with the group of the profile and a certificate of the trusted authority whose key is RSA.
 * Prevents: keys that arrive over a key exchange or a signature outside the profile without anyone noticing.
 */
class KeyFetchGroupsTest {

    private static Path directory;
    private static SSLContext previous;
    private static SSLServerSocket classical;
    private static SSLServerSocket postQuantum;
    private static SSLServerSocket rsaCertificate;

    @BeforeAll
    static void start() throws Exception {
        directory = Files.createTempDirectory("orderhub-key-groups");
        var material = SyntheticTlsMaterial.generate(directory, "Synthetic Issuer CA", "localhost");
        var keys = ("{\"keys\":[" + MlDsaTestSupport.generate("outside").jwk() + "]}").getBytes(StandardCharsets.UTF_8);
        var withRsaKey = SyntheticTlsMaterial.generateWithRsaKey(
                Files.createDirectory(directory.resolve("rsa")), "Synthetic Issuer CA", "localhost");
        previous = SSLContext.getDefault();
        // The client trusts both authorities; each endpoint shows its own certificate.
        var trusted = List.of(certificate(material.caCertificate()), certificate(withRsaKey.caCertificate()));
        SSLContext.setDefault(context(material, "EC", trusted));
        var profile = List.of("ecdsa_secp384r1_sha384");
        classical = endpoint(SSLContext.getDefault(), "x25519", profile, keys);
        postQuantum = endpoint(SSLContext.getDefault(), "SecP384r1MLKEM1024", profile, keys);
        // Its key signs with RSA; the authority signed the certificate with ECDSA, so the endpoint lists both.
        rsaCertificate = endpoint(context(withRsaKey, "RSA", trusted), "SecP384r1MLKEM1024",
                List.of("rsa_pss_rsae_sha384", "ecdsa_secp384r1_sha384"), keys);
    }

    @AfterAll
    static void stop() throws Exception {
        SSLContext.setDefault(previous);
        classical.close();
        postQuantum.close();
        rsaCertificate.close();
        FileSystemUtils.deleteRecursively(directory);
    }

    @Test
    void anEndpointWithoutAPostQuantumGroupIsNotRead() throws Exception {
        try (var source = source(classical)) {
            assertThatThrownBy(() -> keys(source)).isInstanceOf(JWKSetUnavailableException.class);
        }
    }

    @Test
    void anEndpointWithACertificateOutsideTheProfileIsNotRead() throws Exception {
        try (var source = source(rsaCertificate)) {
            assertThatThrownBy(() -> keys(source)).isInstanceOf(JWKSetUnavailableException.class);
        }
    }

    @Test
    void anEndpointWithTheGroupOfTheProfileIsRead() throws Exception {
        try (var source = source(postQuantum)) {
            assertThat(keys(source)).singleElement().extracting(JWK::getKeyID).isEqualTo("outside");
        }
    }

    private static IssuerKeySource source(SSLServerSocket endpoint) {
        return IssuerKeySource.forEndpoint(URI.create("https://localhost:" + endpoint.getLocalPort() + "/jwks"),
                JwkFetchProperties.defaults());
    }

    /** The endpoint names its own group and signatures, so only the client decides whether they are acceptable. */
    private static SSLServerSocket endpoint(SSLContext context, String group, List<String> signatures, byte[] keys)
            throws Exception {
        var endpoint = (SSLServerSocket) context.getServerSocketFactory()
                .createServerSocket(0, 5, InetAddress.getLoopbackAddress());
        var offered = endpoint.getSSLParameters();
        offered.setNamedGroups(new String[] {group});
        offered.setSignatureSchemes(signatures.toArray(String[]::new));
        endpoint.setSSLParameters(offered);
        Thread.ofVirtual().start(() -> serve(endpoint, keys));
        return endpoint;
    }

    private static List<JWK> keys(IssuerKeySource source) throws Exception {
        return source.get(new JWKSelector(new JWKMatcher.Builder().build()), null);
    }

    private static void serve(SSLServerSocket endpoint, byte[] body) {
        while (!endpoint.isClosed()) {
            try (var socket = (SSLSocket) endpoint.accept()) {
                socket.startHandshake();
                socket.getInputStream().read(new byte[4096]);
                socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                        + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().write(body);
                socket.getOutputStream().flush();
            } catch (IOException refusedOrClosed) {
                // The next connection is served; a refused handshake is what the first case expects.
            }
        }
    }

    /** The certificate of the endpoint and the authorities a client trusts, in one context. */
    private static SSLContext context(SyntheticTlsMaterial material, String keyAlgorithm, List<Certificate> authorities)
            throws Exception {
        var certificate = certificate(material.serverCertificate());
        var authority = certificate(material.caCertificate());
        var encoded = Files.readString(material.serverPrivateKey()).replaceAll("-----[^-]+-----|\\s", "");
        var key = KeyFactory.getInstance(keyAlgorithm).generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(encoded)));
        var password = new char[0];
        var own = KeyStore.getInstance("PKCS12");
        own.load(null, null);
        own.setKeyEntry("endpoint", key, password, new Certificate[] {certificate, authority});
        var keyManagers = KeyManagerFactory.getInstance("PKIX");
        keyManagers.init(own, password);
        var trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        for (var index = 0; index < authorities.size(); index++) {
            trusted.setCertificateEntry("authority-" + index, authorities.get(index));
        }
        var trustManagers = TrustManagerFactory.getInstance("PKIX");
        trustManagers.init(trusted);
        var context = SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);
        return context;
    }

    private static Certificate certificate(Path pem) throws Exception {
        try (InputStream input = Files.newInputStream(pem)) {
            return CertificateFactory.getInstance("X.509").generateCertificate(input);
        }
    }
}
