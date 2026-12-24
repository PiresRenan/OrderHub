package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.text.ParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jose.util.JSONObjectUtils;

/**
 * Reads one key set document into one {@link JWKSet} holding both key families.
 *
 * <p>Nimbus reads the classical keys and ignores every key of an unknown type. A small reader of ours adds the
 * {@code AKP} keys of ML-DSA-87 (RFC 9964). It checks format only: {@code kty} is {@code AKP}, {@code alg} is present
 * and is {@code ML-DSA-87}, {@code pub} is exactly 2592 bytes, and {@code use} is absent or {@code sig}. An {@code AKP}
 * key that fails these checks is ignored, like a key of any other unsupported type. A set that carries a private part
 * in any family ({@code priv}, {@code d} and the other RSA private members, or a symmetric key) is refused whole, and nothing of the key reaches a log. This class leaves with the
 * Nimbus line that reads {@code AKP} keys itself.
 */
final class PublicKeySetReader {

    private static final Logger LOGGER = LoggerFactory.getLogger(PublicKeySetReader.class);

    private static final List<String> PRIVATE_MEMBERS = List.of("priv", "d", "p", "q", "dp", "dq", "qi", "oth", "k");

    private PublicKeySetReader() {
    }

    /**
     * Parses a key set document.
     *
     * @param document the JSON text
     * @return the classical keys and the valid ML-DSA-87 keys
     * @throws ParseException when the document is not a key set or carries private key material
     */
    static JWKSet parse(String document) throws ParseException {
        var classical = JWKSet.parse(document);
        var akp = new ArrayList<JWK>();
        List<Object> entries = JSONObjectUtils.getJSONArray(JSONObjectUtils.parse(document), "keys");
        var ignored = 0;
        for (var entry : entries) {
            if (entry instanceof Map<?, ?> any && carriesPrivateMaterial(any)) {
                LOGGER.warn("Public key set refused: it carries private key material");
                throw new ParseException("The key set carries private key material", 0);
            }
            if (!(entry instanceof Map<?, ?> member) || !"AKP".equals(member.get("kty"))) {
                continue;
            }
            var key = read(member);
            if (key == null) {
                ignored++;
            } else {
                akp.add(key);
            }
        }
        if (ignored > 0) {
            LOGGER.warn("Ignored {} AKP key(s) that are not valid ML-DSA-87 public keys", ignored);
        }
        if (akp.isEmpty()) {
            return classical;
        }
        var all = new ArrayList<JWK>(classical.getKeys());
        all.addAll(akp);
        return new JWKSet(all);
    }

    /** True for any private member of any family (RFC 7517, 7518, 8037 and 9964) and for symmetric keys. */
    private static boolean carriesPrivateMaterial(Map<?, ?> member) {
        if ("oct".equals(member.get("kty"))) {
            return true;
        }
        for (var name : PRIVATE_MEMBERS) {
            if (member.containsKey(name)) {
                return true;
            }
        }
        return false;
    }

    private static JWK read(Map<?, ?> member) {
        if (!MlDsaPublicJwk.ALGORITHM.getName().equals(member.get("alg"))) {
            return null;
        }
        var use = member.get("use");
        if (use != null && !"sig".equals(use)) {
            return null;
        }
        var keyId = member.get("kid");
        if (keyId != null && !(keyId instanceof String)) {
            return null;
        }
        if (!(member.get("pub") instanceof String pub)) {
            return null;
        }
        try {
            return MlDsaPublicJwk.of((String) keyId, use == null ? null : KeyUse.SIGNATURE, new Base64URL(pub));
        } catch (RuntimeException notAcceptable) {
            return null;
        }
    }
}
