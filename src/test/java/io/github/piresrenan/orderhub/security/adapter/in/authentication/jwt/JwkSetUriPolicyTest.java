package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Why: a JWK Set is fetched over the network, so plain http is allowed only for a loopback host.
 * Covers: the https rule and the loopback check of the JWK Set URI policy.
 * Prevents: an http JWK Set URI that points at a non-loopback address or host name being accepted.
 */
class JwkSetUriPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost/jwks", "http://127.0.0.1:8080/jwks", "http://[::1]/jwks",
            "https://issuer.example/jwks"})
    void acceptsHttpsAndHttpOnLoopback(String uri) {
        assertThat(JwkSetUriPolicy.require(uri)).hasToString(uri);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://10.0.0.1/jwks", "http://192.168.1.10/jwks", "http://[2001:db8::1]/jwks",
            "http://issuer.example/jwks", "http://127.0.0.1.example/jwks"})
    void refusesHttpOutsideLoopback(String uri) {
        assertThatThrownBy(() -> JwkSetUriPolicy.require(uri))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("JWT JWK Set URI must use https unless it targets loopback");
    }
}
