package io.github.piresrenan.orderhub.orders.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

/**
 * Why: the Idempotency-Key identity is the SHA-384 digest of the key (#68).
 * Scenario: the key "abc", whose SHA-384 value is the FIPS 180-4 test vector.
 * Covers: the 48 exact bytes of the vector.
 * Prevents: a key digest that silently stays SHA-256.
 */
class OrderIdempotencyKeyDigestVectorTest {

    @Test
    void theKeyAbcHasTheFipsSha384Value() {
        var headers = new HttpHeaders();
        headers.add(OrderIdempotencyKeyHeader.NAME, "abc");

        var digest = OrderIdempotencyKeyHeader.requireValid(headers).bytes();

        assertThat(HexFormat.of().formatHex(digest)).isEqualTo("cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed"
                + "8086072ba1e7cc2358baeca134c825a7");
    }
}
