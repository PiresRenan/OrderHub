package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.EncodedKeySpec;
import java.util.LinkedHashMap;
import java.util.Map;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.Requirement;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.KeyRevocation;
import com.nimbusds.jose.jwk.KeyType;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.util.Base64URL;

/**
 * An ML-DSA-87 public key published as a JWK of type {@code AKP} (RFC 9964).
 *
 * <p>The stable Nimbus JOSE+JWT line drops {@code AKP} keys while parsing a key set. This class lets such a key live
 * in the same {@code JWKSet} and the same cache as the classical keys. It holds the public key only; a private part
 * is refused earlier, when the set is read. The public key is built once, from the raw 2592 bytes, by the JDK.
 */
public final class MlDsaPublicJwk extends JWK {

    private static final long serialVersionUID = 1L;

    /** JWK key type of the algorithm key pair family. */
    public static final KeyType KEY_TYPE = new KeyType("AKP", Requirement.OPTIONAL);

    /** The only algorithm this key family may carry. */
    public static final JWSAlgorithm ALGORITHM = new JWSAlgorithm("ML-DSA-87", Requirement.OPTIONAL);

    /** Exact length of an ML-DSA-87 public key. The JDK key factory also accepts shorter keys, so we check. */
    public static final int PUBLIC_KEY_BYTES = 2592;

    private final Base64URL publicKeyBytes;
    private final transient PublicKey publicKey;

    private MlDsaPublicJwk(String keyId, KeyUse use, Base64URL publicKeyBytes, PublicKey publicKey) {
        super(KEY_TYPE, use, null, ALGORITHM, keyId, null, null, null, null, null, null, null, null, null);
        this.publicKeyBytes = publicKeyBytes;
        this.publicKey = publicKey;
    }

    /**
     * Builds the key after checking its format.
     *
     * @param keyId key identifier, may be null
     * @param use declared use, null or signature
     * @param publicKeyBytes the {@code pub} member, base64url
     * @return the key
     * @throws IllegalArgumentException when {@code pub} is not exactly 2592 bytes or the JDK refuses it
     */
    public static MlDsaPublicJwk of(String keyId, KeyUse use, Base64URL publicKeyBytes) {
        var raw = publicKeyBytes.decode();
        if (raw.length != PUBLIC_KEY_BYTES) {
            throw new IllegalArgumentException("ML-DSA-87 public key must be exactly 2592 bytes");
        }
        try {
            var key = KeyFactory.getInstance("ML-DSA-87").generatePublic(new RawKeySpec(raw));
            return new MlDsaPublicJwk(keyId, use, publicKeyBytes, key);
        } catch (GeneralSecurityException refused) {
            throw new IllegalArgumentException("ML-DSA-87 public key is not acceptable");
        }
    }

    /** The JDK public key, for the signature verifier. */
    public PublicKey publicKey() {
        return publicKey;
    }

    @Override
    public LinkedHashMap<String, ?> getRequiredParams() {
        var required = new LinkedHashMap<String, String>();
        required.put("alg", ALGORITHM.getName());
        required.put("kty", KEY_TYPE.getValue());
        required.put("pub", publicKeyBytes.toString());
        return required;
    }

    @Override
    public boolean isPrivate() {
        return false;
    }

    @Override
    public JWK toPublicJWK() {
        return this;
    }

    @Override
    public JWK toRevokedJWK(KeyRevocation keyRevocation) {
        throw new UnsupportedOperationException("Revocation marks are not supported for ML-DSA-87 keys");
    }

    @Override
    public int size() {
        return PUBLIC_KEY_BYTES * Byte.SIZE;
    }

    @Override
    public Map<String, Object> toJSONObject() {
        var json = super.toJSONObject();
        json.put("pub", publicKeyBytes.toString());
        return json;
    }

    /** The JDK reads a raw public key through a key specification with the format {@code RAW}. */
    private static final class RawKeySpec extends EncodedKeySpec {
        RawKeySpec(byte[] encoded) {
            super(encoded);
        }

        @Override
        public String getFormat() {
            return "RAW";
        }
    }
}
