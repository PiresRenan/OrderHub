package io.github.piresrenan.orderhub.security.support;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Arrays;

import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;

/**
 * Synthetic ML-DSA-87 material for tests: key pairs from the JDK, the public key as an {@code AKP} JWK, and compact
 * JWS signing with the JDK {@link Signature}. Test-only; nothing here is a trust anchor.
 */
public final class MlDsaTestSupport {

    private static final int PUBLIC_KEY_BYTES = 2592;

    private MlDsaTestSupport() {
    }

    /**
     * A synthetic ML-DSA-87 key pair.
     *
     * @param keyId key identifier published in the key set
     * @param privateKey signing key
     * @param rawPublicKey the 2592 raw public key bytes (the {@code pub} member)
     */
    public record Pair(String keyId, PrivateKey privateKey, byte[] rawPublicKey) {

        /** The key as an {@code AKP} JWK member of a key set. */
        public String jwk() {
            return "{\"kty\":\"AKP\",\"alg\":\"ML-DSA-87\",\"kid\":\"" + keyId + "\",\"pub\":\""
                    + Base64URL.encode(rawPublicKey) + "\"}";
        }
    }

    /**
     * Generates a fresh key pair.
     *
     * @param keyId key identifier
     * @return the pair
     */
    public static Pair generate(String keyId) {
        try {
            var pair = KeyPairGenerator.getInstance("ML-DSA-87").generateKeyPair();
            var encoded = pair.getPublic().getEncoded();
            return new Pair(keyId, pair.getPrivate(),
                    Arrays.copyOfRange(encoded, encoded.length - PUBLIC_KEY_BYTES, encoded.length));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("The JDK has no ML-DSA-87 key generator", unavailable);
        }
    }

    /**
     * Signs a compact JWS over the given header and payload JSON texts.
     *
     * @param key signing pair
     * @param headerJson exact header JSON
     * @param payloadJson exact payload
     * @return {@code header.payload.signature}
     */
    public static String sign(Pair key, String headerJson, String payloadJson) {
        var signingInput = Base64URL.encode(headerJson.getBytes(StandardCharsets.UTF_8)) + "."
                + Base64URL.encode(payloadJson.getBytes(StandardCharsets.UTF_8));
        try {
            var signer = Signature.getInstance("ML-DSA-87");
            signer.initSign(key.privateKey());
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + Base64URL.encode(signer.sign());
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("ML-DSA-87 signing failed", failure);
        }
    }

    /**
     * Signs a JWT with the standard header ({@code alg}, {@code kid}).
     *
     * @param key signing pair
     * @param claims claims set
     * @return compact JWT
     */
    public static String token(Pair key, JWTClaimsSet claims) {
        return sign(key, "{\"alg\":\"ML-DSA-87\",\"kid\":\"" + key.keyId() + "\"}", claims.toString());
    }
}
