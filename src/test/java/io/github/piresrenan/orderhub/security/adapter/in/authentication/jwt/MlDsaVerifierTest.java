package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.util.Base64URL;

import io.github.piresrenan.orderhub.security.support.MlDsaTestSupport;
import io.github.piresrenan.orderhub.security.support.Rfc9964MlDsa87Example;

/** ML-DSA-87 signature verification, on the official example and on our own signatures. */
class MlDsaVerifierTest {

    private static MlDsaPublicJwk officialKey() {
        return MlDsaPublicJwk.of(Rfc9964MlDsa87Example.KEY_ID, null, new Base64URL(Rfc9964MlDsa87Example.PUB));
    }

    private static boolean verifies(String compact, MlDsaPublicJwk key) throws Exception {
        return JWSObject.parse(compact).verify(new MlDsaVerifier(key.publicKey()));
    }

    private static String replaceSegment(String compact, int index, String replacement) {
        var parts = compact.split("\\.", -1);
        parts[index] = replacement;
        return String.join(".", parts);
    }

    private static String flipFirstByte(String segment) {
        var bytes = new Base64URL(segment).decode();
        bytes[0] ^= 0x01;
        return Base64URL.encode(bytes).toString();
    }

    @Test
    void theOfficialExampleVerifies() throws Exception {
        // Why: the RFC 9964 example was produced by another implementation; it proves we agree with the standard.
        // Covers: the published key, the published 4627-byte signature and the published signing input.
        // Prevents: a verifier that only verifies what our own signer produces.
        assertThat(verifies(Rfc9964MlDsa87Example.JWS, officialKey())).isTrue();
    }

    @Test
    void aSingleChangedByteInSignatureHeaderOrPayloadFails() throws Exception {
        // Why: integrity of all three parts is the whole point of the signature.
        // Covers: the first byte of each part, the last byte of the signature, and a header that decodes differently.
        // Prevents: a verifier that checks only part of the input, or one that always answers true.
        var jws = Rfc9964MlDsa87Example.JWS;
        var parts = jws.split("\\.");

        assertThat(verifies(replaceSegment(jws, 2, flipFirstByte(parts[2])), officialKey())).isFalse();
        var signature = new Base64URL(parts[2]).decode();
        signature[signature.length - 1] ^= 0x01;
        assertThat(verifies(replaceSegment(jws, 2, Base64URL.encode(signature).toString()), officialKey())).isFalse();
        assertThat(verifies(replaceSegment(jws, 1, flipFirstByte(parts[1])), officialKey())).isFalse();
        var header = new String(new Base64URL(parts[0]).decode(), StandardCharsets.UTF_8)
                .replace("\"kid\"", "\"kid \"");
        assertThat(verifies(replaceSegment(jws, 0, Base64URL.encode(header).toString()), officialKey())).isFalse();
    }

    @Test
    void aSignatureOfTheWrongLengthFails() throws Exception {
        // Why: the signature size is fixed at 4627 bytes; anything else is not a signature of this algorithm.
        // Covers: one byte short, one byte long, and a single byte.
        // Prevents: handing a malformed signature to the JDK and trusting its leniency.
        var jws = Rfc9964MlDsa87Example.JWS;
        var signature = new Base64URL(jws.split("\\.")[2]).decode();

        assertThat(signature).hasSize(MlDsaVerifier.SIGNATURE_BYTES);
        for (var length : new int[] {signature.length - 1, signature.length + 1, 1}) {
            var changed = java.util.Arrays.copyOf(signature, length);
            assertThat(verifies(replaceSegment(jws, 2, Base64URL.encode(changed).toString()), officialKey()))
                    .as("%d bytes", length).isFalse();
        }
    }

    @Test
    void anotherKeyDoesNotVerify() throws Exception {
        // Why: a signature is bound to one key.
        // Covers: a signature made by a freshly generated key checked against the official key, and the reverse.
        // Prevents: a verifier that ignores the key.
        var own = MlDsaTestSupport.generate("own");
        var ownJws = MlDsaTestSupport.sign(own, "{\"alg\":\"ML-DSA-87\"}", "{\"sub\":\"x\"}");
        var ownKey = MlDsaPublicJwk.of("own", null, Base64URL.encode(own.rawPublicKey()));

        assertThat(verifies(ownJws, ownKey)).isTrue();
        assertThat(verifies(ownJws, officialKey())).isFalse();
        assertThat(verifies(Rfc9964MlDsa87Example.JWS, ownKey)).isFalse();
    }

    @Test
    void aHeaderThatNamesAnotherAlgorithmFails() throws Exception {
        // Why: the verifier serves one algorithm; a header naming another must not reach the signature check.
        // Covers: the official signing input re-labelled with RS256 and with ML-DSA-65.
        // Prevents: verifying under a parameter set the token did not claim.
        var own = MlDsaTestSupport.generate("own");
        var ownKey = MlDsaPublicJwk.of("own", null, Base64URL.encode(own.rawPublicKey()));
        for (var alg : new String[] {"RS256", "ML-DSA-65"}) {
            var relabelled = MlDsaTestSupport.sign(own, "{\"alg\":\"" + alg + "\"}", "{\"sub\":\"x\"}");
            assertThat(verifies(relabelled, ownKey)).as(alg).isFalse();
        }
    }

    @Test
    void anUnknownCriticalHeaderIsRefusedAsWithClassicalKeys() throws Exception {
        // Why: RFC 7515 forbids ignoring a critical parameter nobody understands.
        // Covers: a correctly signed token whose header carries an undeclared crit entry.
        // Prevents: honouring a signature while ignoring a mandatory extension.
        var own = MlDsaTestSupport.generate("own");
        var ownKey = MlDsaPublicJwk.of("own", null, Base64URL.encode(own.rawPublicKey()));
        var signed = MlDsaTestSupport.sign(own, "{\"alg\":\"ML-DSA-87\",\"crit\":[\"exp-extension\"],\"exp-extension\":1}",
                "{\"sub\":\"x\"}");

        assertThat(verifies(signed, ownKey)).isFalse();
    }

    @Test
    void theVerifierDeclaresItsOneAlgorithmAndTheClassicalCriticalParameters() {
        // Why: the processor consults these to decide what a verifier may be asked to check.
        // Covers: supported algorithms and critical-parameter declarations.
        // Prevents: a verifier advertised for algorithms it cannot check.
        var verifier = new MlDsaVerifier(officialKey().publicKey());

        assertThat(verifier.supportedJWSAlgorithms()).containsExactly(MlDsaPublicJwk.ALGORITHM);
        assertThat(verifier.getDeferredCriticalHeaderParams()).isEmpty();
        assertThat(verifier.getProcessedCriticalHeaderParams()).isEqualTo(Set.of("b64"));
    }

    @Test
    void aShortPublicKeyIsRefusedBeforeTheJdkSeesIt() {
        // Why: the JDK key factory accepts a 2591-byte key; our own length check is the only guard.
        // Covers: 2591 and 2593 bytes through the key constructor.
        // Prevents: building a verifier on a truncated key.
        for (var length : new int[] {2591, 2593}) {
            var bytes = java.util.Arrays.copyOf(new Base64URL(Rfc9964MlDsa87Example.PUB).decode(), length);
            org.assertj.core.api.Assertions.assertThatThrownBy(
                    () -> MlDsaPublicJwk.of("k", null, Base64URL.encode(bytes)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
