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
 * profile.
 * Prevents: keys that arrive over a key exchange outside the profile without anyone noticing.
 */
class KeyFetchGroupsTest {

    private static Path directory;
    private static SSLContext previous;
    private static SSLServerSocket classical;
    private static SSLServerSocket postQuantum;

    @BeforeAll
    static void start() throws Exception {
        directory = Files.createTempDirectory("orderhub-key-groups");
        var material = SyntheticTlsMaterial.generate(directory, "Synthetic Issuer CA", "localhost");
        var keys = ("{\"keys\":[" + MlDsaTestSupport.generate("outside").jwk() + "]}").getBytes(StandardCharsets.UTF_8);
        previous = SSLContext.getDefault();
        SSLContext.setDefault(context(material));
        classical = endpoint("x25519", keys);
        postQuantum = endpoint("SecP384r1MLKEM1024", keys);
    }

    @AfterAll
    static void stop() throws Exception {
        SSLContext.setDefault(previous);
        classical.close();
        postQuantum.close();
        FileSystemUtils.deleteRecursively(directory);
    }

    @Test
    void anEndpointWithoutAPostQuantumGroupIsNotRead() throws Exception {
        try (var source = source(classical)) {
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

    private static SSLServerSocket endpoint(String group, byte[] keys) throws Exception {
        var endpoint = (SSLServerSocket) SSLContext.getDefault().getServerSocketFactory()
                .createServerSocket(0, 5, InetAddress.getLoopbackAddress());
        var offered = endpoint.getSSLParameters();
        offered.setNamedGroups(new String[] {group});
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

    /** The certificate of the endpoint and the authority a client trusts, in one context. */
    private static SSLContext context(SyntheticTlsMaterial material) throws Exception {
        var certificate = certificate(material.serverCertificate());
        var authority = certificate(material.caCertificate());
        var encoded = Files.readString(material.serverPrivateKey()).replaceAll("-----[^-]+-----|\\s", "");
        var key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(encoded)));
        var password = new char[0];
        var own = KeyStore.getInstance("PKCS12");
        own.load(null, null);
        own.setKeyEntry("endpoint", key, password, new Certificate[] {certificate, authority});
        var keyManagers = KeyManagerFactory.getInstance("PKIX");
        keyManagers.init(own, password);
        var trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("authority", authority);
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
