package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.text.ParseException;

import org.junit.jupiter.api.Test;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.Base64URL;

import io.github.piresrenan.orderhub.security.support.Rfc9964MlDsa87Example;

/** Format-only reading of {@code AKP} keys next to the classical ones. */
class PublicKeySetReaderTest {

    private static final String PUB = Rfc9964MlDsa87Example.PUB;

    private static String akp(String alg, String pub, String extra) {
        return "{\"kty\":\"AKP\"" + (alg == null ? "" : ",\"alg\":\"" + alg + "\"") + ",\"kid\":\"k\",\"pub\":\"" + pub
                + "\"" + extra + "}";
    }

    private static String set(String... keys) {
        return "{\"keys\":[" + String.join(",", keys) + "]}";
    }

    private static String shortened(int bytes) {
        return Base64URL.encode(java.util.Arrays.copyOf(new Base64URL(PUB).decode(), bytes)).toString();
    }

    @Test
    void readsTheOfficialExampleKey() throws Exception {
        // Why: the RFC 9964 example is the only independent proof that our reading matches the standard.
        // Covers: kty, alg, kid and the 2592-byte pub of the published ML-DSA-87 example.
        // Prevents: a reader that agrees only with our own generated keys.
        var keys = PublicKeySetReader.parse(Rfc9964MlDsa87Example.keySetJson()).getKeys();

        assertThat(keys).hasSize(1);
        assertThat(keys.get(0)).isInstanceOf(MlDsaPublicJwk.class);
        assertThat(keys.get(0).getKeyID()).isEqualTo(Rfc9964MlDsa87Example.KEY_ID);
        assertThat(keys.get(0).getAlgorithm().getName()).isEqualTo("ML-DSA-87");
    }

    @Test
    void bothFamiliesComeFromTheSameDocument() throws Exception {
        // Why: one fetch and one cache must serve classical and ML-DSA keys alike.
        // Covers: an RSA key and an AKP key in one set.
        // Prevents: a second fetch or a second cache for the new family.
        var rsa = new RSAKeyGenerator(2048).keyID("rsa").generate().toPublicJWK();
        var document = "{\"keys\":[" + rsa.toJSONString() + "," + akp("ML-DSA-87", PUB, "") + "]}";

        var keys = PublicKeySetReader.parse(document).getKeys();

        assertThat(keys).hasSize(2);
        assertThat(keys).anyMatch(RSAKey.class::isInstance);
        assertThat(keys).anyMatch(MlDsaPublicJwk.class::isInstance);
    }

    @Test
    void aPublicKeyOfAnyOtherLengthIsIgnored() throws Exception {
        // Why: the JDK key factory accepts a truncated ML-DSA key, so the exact length is ours to enforce.
        // Covers: 2591 and 2593 bytes, and an empty value.
        // Prevents: accepting a key of the wrong size.
        for (var bytes : new int[] {2591, 2593, 2560, 0, 1}) {
            assertThat(PublicKeySetReader.parse(set(akp("ML-DSA-87", shortened(bytes), ""))).getKeys())
                    .as("%d bytes", bytes).isEmpty();
        }
    }

    @Test
    void anAkpKeyWithoutTheExactAlgorithmIsIgnored() throws Exception {
        // Why: alg is mandatory for AKP and only ML-DSA-87 is supported; other parameter sets must not be guessed.
        // Covers: alg missing, ML-DSA-65, ML-DSA-44, lowercase and an unrelated algorithm.
        // Prevents: reading a key under a different parameter set than the one it was issued for.
        for (var alg : new String[] {null, "ML-DSA-65", "ML-DSA-44", "ml-dsa-87", "RS256", ""}) {
            assertThat(PublicKeySetReader.parse(set(akp(alg, PUB, ""))).getKeys()).as("alg %s", alg).isEmpty();
        }
    }

    @Test
    void anAkpKeyForAnotherUseIsIgnoredAndSigIsKept() throws Exception {
        // Why: an encryption key must never verify a signature.
        // Covers: use enc, use sig and no use.
        // Prevents: ignoring the declared use.
        assertThat(PublicKeySetReader.parse(set(akp("ML-DSA-87", PUB, ",\"use\":\"enc\""))).getKeys()).isEmpty();
        assertThat(PublicKeySetReader.parse(set(akp("ML-DSA-87", PUB, ",\"use\":\"sig\""))).getKeys()).hasSize(1);
        assertThat(PublicKeySetReader.parse(set(akp("ML-DSA-87", PUB, ""))).getKeys()).hasSize(1);
    }

    @Test
    void aSetCarryingAPrivatePartIsRefusedWholeWithoutShowingTheKey() {
        // Why: a key set that publishes private key material is a leak at the issuer, and nothing in it is trusted.
        // Covers: one valid public key next to one AKP entry with a priv member.
        // Prevents: using the valid key anyway, and printing the key in the error.
        var privatePart = "c2VjcmV0LXByaXZhdGUta2V5LWNhbmFyeQ";
        var document = set(akp("ML-DSA-87", PUB, ""), akp("ML-DSA-87", PUB, ",\"priv\":\"" + privatePart + "\""));

        assertThatThrownBy(() -> PublicKeySetReader.parse(document)).isInstanceOf(ParseException.class)
                .satisfies(error -> assertThat(String.valueOf(error.getMessage())).doesNotContain(privatePart, PUB));
    }

    @Test
    void aSetCarryingPrivateMaterialOfAnyFamilyIsRefusedWhole() throws Exception {
        // Why: a private key that was published is a lost key, whatever the family, and nothing in that set is trusted.
        // Covers: an RSA key with d, an EC key with d, an OKP key with d and a symmetric key, each next to a valid key.
        // Prevents: dropping the private part and using the rest, or refusing only the AKP family.
        var good = akp("ML-DSA-87", PUB, "");
        var rsa = new RSAKeyGenerator(2048).keyID("rsa").generate();
        var ec = new com.nimbusds.jose.jwk.gen.ECKeyGenerator(com.nimbusds.jose.jwk.Curve.P_384).keyID("ec").generate();
        var okp = "{\"kty\":\"OKP\",\"crv\":\"Ed25519\",\"kid\":\"okp\","
                + "\"x\":\"11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo\","
                + "\"d\":\"nWGxne_9WmC6hEr0kuwsxERJxWl7MmkZcDusAxyuf2A\"}";
        var symmetric = "{\"kty\":\"oct\",\"kid\":\"sym\",\"k\":\"c2VjcmV0LXN5bW1ldHJpYy1rZXktY2FuYXJ5\"}";

        for (var privateKey : new String[] {rsa.toJSONString(), ec.toJSONString(), okp, symmetric}) {
            assertThatThrownBy(() -> PublicKeySetReader.parse(set(good, privateKey))).isInstanceOf(ParseException.class)
                    .satisfies(error -> assertThat(String.valueOf(error.getMessage())).doesNotContain("c2VjcmV0"));
        }
        assertThat(PublicKeySetReader.parse(set(good, rsa.toPublicJWK().toJSONString(), ec.toPublicJWK().toJSONString()))
                .getKeys()).hasSize(3);
    }

    @Test
    void keysOfOtherTypesAreIgnoredAsBefore() throws Exception {
        // Why: a key set may carry types we do not use; they must neither fail the set nor be trusted.
        // Covers: an unknown kty next to a valid AKP key.
        // Prevents: failing the whole set on an unknown member.
        var document = set("{\"kty\":\"XYZ\",\"kid\":\"x\"}", akp("ML-DSA-87", PUB, ""));

        assertThat(PublicKeySetReader.parse(document).getKeys()).hasSize(1);
    }

    @Test
    void aPublicKeyThatIsNotAStringIsIgnored() throws Exception {
        // Why: the reader must tolerate hostile shapes without throwing unexpected exceptions.
        // Covers: pub as a number, an array and null.
        // Prevents: a ClassCastException escaping the key fetch.
        for (var pub : new String[] {"1", "[\"a\"]", "null"}) {
            var document = set("{\"kty\":\"AKP\",\"alg\":\"ML-DSA-87\",\"kid\":\"k\",\"pub\":" + pub + "}");
            assertThat(PublicKeySetReader.parse(document).getKeys()).as(pub).isEmpty();
        }
    }

    @Test
    void aDocumentWithoutKeysIsStillAParseFailure() throws Exception {
        // Why: an HTML page or a bare object must never read as an empty key set.
        // Covers: the existing Nimbus rule, kept through the combined reader.
        // Prevents: the extra reader loosening the shape check.
        assertThatThrownBy(() -> PublicKeySetReader.parse("{}")).isInstanceOf(ParseException.class);
        assertThatThrownBy(() -> PublicKeySetReader.parse("<html>")).isInstanceOf(ParseException.class);
        assertThat(JWKSet.parse(set()).getKeys()).isEmpty();
    }
}
