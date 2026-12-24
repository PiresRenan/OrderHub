package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;

import com.nimbusds.jose.util.Base64URL;

/** The routing decoder must never repeat hostile token content in its messages. */
class ConfiguredIssuerJwtDecoderTest {

    private static final ConfiguredIssuerJwtDecoder DECODER = new ConfiguredIssuerJwtDecoder(Map.of());

    private static String encryptedToken(String algorithm) {
        var header = "{\"alg\":\"" + algorithm + "\",\"enc\":\"A256GCM\"}";
        return Base64URL.encode(header) + "." + Base64URL.encode("k") + "." + Base64URL.encode("i") + "."
                + Base64URL.encode("c") + "." + Base64URL.encode("t");
    }

    @Test
    void anUnsupportedAlgorithmNameIsPrintedSafely() {
        // Why: the algorithm name comes from the token, so it is hostile input until it is checked.
        // Covers: a short plain name, an oversized name and a name with characters outside the safe set.
        // Prevents: reflecting an attacker-chosen string into an exception message that reaches a log.
        assertThatThrownBy(() -> DECODER.decode(encryptedToken("RSA-OAEP"))).isInstanceOf(BadJwtException.class)
                .hasMessageContaining("RSA-OAEP");
        var oversized = "A".repeat(500);
        assertThatThrownBy(() -> DECODER.decode(encryptedToken(oversized))).isInstanceOf(BadJwtException.class)
                .satisfies(error -> assertThat(error.getMessage()).doesNotContain(oversized).hasSizeLessThan(100));
        assertThatThrownBy(() -> DECODER.decode(encryptedToken("evil name\\nforged log line")))
                .isInstanceOf(BadJwtException.class)
                .satisfies(error -> assertThat(error.getMessage()).doesNotContain("evil", "forged"));
    }
}
