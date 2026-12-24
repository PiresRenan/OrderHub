package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

import io.github.piresrenan.orderhub.security.support.MlDsaTestSupport;

/**
 * Per-issuer algorithms through the real decoder: a real key server publishing an RSA key and an ML-DSA-87 key, the
 * production key source, verifier and validation policy.
 */
class IssuerJwtDecoderAlgorithmsTest {

    private static final String ISSUER = "https://issuer.example.test";
    private static final String AUDIENCE = "https://api.example.test";

    private static HttpServer server;
    private static RSAKey rsa;
    private static MlDsaTestSupport.Pair ml;
    private static MlDsaTestSupport.Pair unpublished;
    private static String uri;
    private static JwtDecoder both;
    private static JwtDecoder mlOnly;
    private static JwtDecoder rsOnly;

    @BeforeAll
    static void start() throws Exception {
        rsa = new RSAKeyGenerator(2048).keyID("rsa-key").generate();
        ml = MlDsaTestSupport.generate("ml-key");
        unpublished = MlDsaTestSupport.generate("unpublished");
        var body = ("{\"keys\":[" + rsa.toPublicJWK().toJSONString() + "," + ml.jwk() + "]}")
                .getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        uri = "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
        both = decoder(TokenAlgorithm.ML_DSA_87, TokenAlgorithm.RS256);
        mlOnly = decoder(TokenAlgorithm.ML_DSA_87);
        rsOnly = decoder(TokenAlgorithm.RS256);
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    private static JwtDecoder decoder(TokenAlgorithm... algorithms) {
        return IssuerJwtDecoderFactory.create(ISSUER, AUDIENCE, uri, JwtTokenProfile.GENERIC, List.of(),
                new java.util.LinkedHashSet<>(List.of(algorithms)), JwkFetchProperties.defaults());
    }

    private static JWTClaimsSet.Builder claims() {
        return new JWTClaimsSet.Builder().issuer(ISSUER).subject("synthetic-user").audience(AUDIENCE)
                .issueTime(Date.from(Instant.now().minusSeconds(5)))
                .expirationTime(Date.from(Instant.now().plusSeconds(300)));
    }

    private static String mlToken() {
        return MlDsaTestSupport.token(ml, claims().build());
    }

    private static String rsToken() throws Exception {
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(rsa.getKeyID()).build(),
                claims().build());
        jwt.sign(new RSASSASigner(rsa));
        return jwt.serialize();
    }

    private static String replacePart(String token, int index, String replacement) {
        var parts = token.split("\\.", -1);
        parts[index] = replacement;
        return String.join(".", parts);
    }

    private static String flipFirstByte(String part) {
        var bytes = new Base64URL(part).decode();
        bytes[0] ^= 0x01;
        return Base64URL.encode(bytes).toString();
    }

    @Test
    void anMlDsaTokenIsAcceptedWhenTheIssuerDeclaresMlDsa() {
        // Why: this is the feature; a real ML-DSA-87 token must pass the full production path.
        // Covers: fetch, AKP reading, JDK verification, issuer, audience and date validation.
        // Prevents: ML-DSA support that works only in isolated unit tests.
        for (var decoder : List.of(mlOnly, both)) {
            var jwt = decoder.decode(mlToken());
            assertThat(jwt.getSubject()).isEqualTo("synthetic-user");
            assertThat(jwt.getHeaders()).containsEntry("alg", "ML-DSA-87");
        }
    }

    @Test
    void anRs256TokenIsAcceptedOnlyWhenTheIssuerDeclaresRs256() throws Exception {
        // Why: RS256 stays for today's issuers but only where declared.
        // Covers: RS256 accepted by the RS256 and mixed decoders, refused by the ML-DSA-only one, naming the algorithm.
        // Prevents: an algorithm accepted because the key set happens to hold its key.
        var token = rsToken();

        assertThat(rsOnly.decode(token).getSubject()).isEqualTo("synthetic-user");
        assertThat(both.decode(token).getSubject()).isEqualTo("synthetic-user");
        assertThatThrownBy(() -> mlOnly.decode(token)).isInstanceOf(BadJwtException.class).hasMessageContaining("RS256");
    }

    @Test
    void anMlDsaTokenIsRefusedWhenTheIssuerDeclaresOnlyRs256() {
        // Why: the algorithm comes from the issuer's configuration, not from the token.
        // Covers: an ML-DSA token against an RS256-only decoder, the key being published.
        // Prevents: the token choosing the verification path.
        assertThatThrownBy(() -> rsOnly.decode(mlToken())).isInstanceOf(BadJwtException.class)
                .hasMessageContaining("ML-DSA-87");
    }

    @Test
    void noneIsRefusedAndNamed() {
        // Why: an unsecured token carries no signature at all.
        // Covers: a PlainJWT with valid claims against every decoder.
        // Prevents: accepting alg none, and an error that does not say what was refused.
        var plain = new PlainJWT(claims().build()).serialize();
        for (var decoder : List.of(mlOnly, rsOnly, both)) {
            assertThatThrownBy(() -> decoder.decode(plain)).isInstanceOf(BadJwtException.class).hasMessageContaining("none");
        }
    }

    @Test
    void hmacIsRefusedAndNamedEvenWhenTheKeyIsPublic() throws Exception {
        // Why: the classic confusion attack signs with HMAC using the public key as the secret.
        // Covers: an HS256 token signed with a secret, against every decoder.
        // Prevents: any HMAC verification path, and an error that does not name the algorithm.
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(rsa.getKeyID()).build(), claims().build());
        jwt.sign(new MACSigner(new byte[32]));
        var token = jwt.serialize();

        for (var decoder : List.of(mlOnly, rsOnly, both)) {
            assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class)
                    .hasMessageContaining("HS256");
        }
    }

    @Test
    void anAlgorithmOutsideTheListIsRefusedAndNamed() {
        // Why: anything but the two declared algorithms is out, whatever the signature looks like.
        // Covers: ES256, PS256, EdDSA and ML-DSA-65 headers with arbitrary signatures.
        // Prevents: falling through to a verifier for an algorithm nobody configured.
        for (var alg : new String[] {"ES256", "PS256", "EdDSA", "ML-DSA-65", "RS512"}) {
            var token = Base64URL.encode("{\"alg\":\"" + alg + "\",\"kid\":\"rsa-key\"}") + "."
                    + Base64URL.encode(claims().build().toString()) + "." + Base64URL.encode(new byte[64]);
            for (var decoder : List.of(mlOnly, rsOnly, both)) {
                assertThatThrownBy(() -> decoder.decode(token)).as(alg).isInstanceOf(BadJwtException.class)
                        .hasMessageContaining(alg);
            }
        }
    }

    @Test
    void aKeyOfTheOtherFamilyNeverVerifies() throws Exception {
        // Why: an RSA key must not serve an ML-DSA token and the reverse, even under a matching kid.
        // Covers: an ML-DSA token carrying the RSA key's kid, and an RS256 token carrying the AKP key's kid.
        // Prevents: key selection by kid alone.
        var mlWithRsaKid = MlDsaTestSupport.sign(ml,
                "{\"alg\":\"ML-DSA-87\",\"kid\":\"" + rsa.getKeyID() + "\"}", claims().build().toString());
        var rsWithMlKid = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(ml.keyId()).build(),
                claims().build());
        rsWithMlKid.sign(new RSASSASigner(rsa));

        assertThatThrownBy(() -> both.decode(mlWithRsaKid)).isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> both.decode(rsWithMlKid.serialize())).isInstanceOf(BadJwtException.class);
    }

    @Test
    void aSignatureHeaderOrPayloadChangedByOneByteIsRefused() {
        // Why: a verifier that skips any of the three parts accepts forged tokens.
        // Covers: the first byte of the signature, the header (kid mutated) and the payload (subject mutated).
        // Prevents: partial verification or a verifier that always says yes.
        var token = mlToken();
        var parts = token.split("\\.");

        assertThatThrownBy(() -> both.decode(replacePart(token, 2, flipFirstByte(parts[2])))).isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> both.decode(replacePart(token, 0,
                Base64URL.encode("{\"alg\":\"ML-DSA-87\",\"kid\":\"ml-key\",\"x\":1}").toString())))
                .isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> both.decode(replacePart(token, 1,
                Base64URL.encode(claims().subject("someone-else").build().toString()).toString())))
                .isInstanceOf(BadJwtException.class);
    }

    @Test
    void aSignatureOfTheWrongLengthIsRefused() {
        // Why: 4627 bytes exactly; the length is part of the algorithm.
        // Covers: one byte short and one byte long.
        // Prevents: leaving the length to the JDK.
        var token = mlToken();
        var signature = new Base64URL(token.split("\\.")[2]).decode();
        for (var length : new int[] {signature.length - 1, signature.length + 1}) {
            var changed = replacePart(token, 2, Base64URL.encode(java.util.Arrays.copyOf(signature, length)).toString());
            assertThatThrownBy(() -> both.decode(changed)).as("%d", length).isInstanceOf(BadJwtException.class);
        }
    }

    @Test
    void aTokenSignedByAnUnpublishedKeyIsRefused() {
        // Why: trust comes only from the issuer's published keys.
        // Covers: a valid ML-DSA token from a key that is not in the set, under the published kid and under its own.
        // Prevents: verifying against anything but the published key.
        var underPublishedKid = MlDsaTestSupport.sign(unpublished,
                "{\"alg\":\"ML-DSA-87\",\"kid\":\"" + ml.keyId() + "\"}", claims().build().toString());
        var underOwnKid = MlDsaTestSupport.token(unpublished, claims().build());

        assertThatThrownBy(() -> both.decode(underPublishedKid)).isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> both.decode(underOwnKid)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void anUnknownCriticalHeaderIsRefused() {
        // Why: a critical parameter nobody understands must fail the token, for ML-DSA as for classical keys.
        // Covers: a correctly signed ML-DSA token whose header lists an undeclared crit entry.
        // Prevents: honouring the signature while ignoring a mandatory extension.
        var token = MlDsaTestSupport.sign(ml, "{\"alg\":\"ML-DSA-87\",\"kid\":\"ml-key\",\"crit\":[\"x\"],\"x\":1}",
                claims().build().toString());

        assertThatThrownBy(() -> both.decode(token)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void theSharedClaimPolicyStillAppliesToMlDsaTokens() {
        // Why: ML-DSA changes the signature, not the trust rules.
        // Covers: wrong issuer, wrong audience, expired and not yet valid, each correctly signed.
        // Prevents: a new code path that skips claim validation.
        var now = Instant.now();
        var wrongIssuer = MlDsaTestSupport.token(ml, claims().issuer("https://other.example.test").build());
        var wrongAudience = MlDsaTestSupport.token(ml, claims().audience("https://other-api.example.test").build());
        var expired = MlDsaTestSupport.token(ml, claims().expirationTime(Date.from(now.minusSeconds(120))).build());
        var early = MlDsaTestSupport.token(ml, claims().notBeforeTime(Date.from(now.plusSeconds(600))).build());

        for (var token : List.of(wrongIssuer, wrongAudience, expired, early)) {
            assertThatThrownBy(() -> both.decode(token)).isInstanceOf(BadJwtException.class);
        }
    }
}
