package io.github.piresrenan.orderhub.bootstrap.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.github.piresrenan.orderhub.bootstrap.application.port.in.FirstOperatorBootstrapRequest;

/**
 * Why: the ceremony fingerprint identifies the exact request that completed the first-operator bootstrap and moves
 * to SHA-384 (#68).
 * Scenario: one fixed request.
 * Covers: the exact 96-character lowercase hex value, computed independently of the production code, and that a
 * different operation id gives a different value.
 * Prevents: a fingerprint that silently stays SHA-256 (64 characters).
 */
class FirstOperatorRequestFingerprintTest {

    private static final String KNOWN_VECTOR = "ae9fa6e1aa274f6db6e5a5d6df71de31bf1b71172039a7e91115a4e49a8f0981"
            + "e310dff0c70e1c09944344abccf3996b";

    @Test
    void producesTheKnownSha384Value() {
        var request = new FirstOperatorBootstrapRequest("https://issuer.example.test", "subject-1",
                UUID.fromString("44444444-4444-4444-8444-444444444444"));

        assertThat(FirstOperatorRequestFingerprint.of(request)).matches("[0-9a-f]{96}").isEqualTo(KNOWN_VECTOR);
    }

    @Test
    void anotherOperationGivesAnotherValue() {
        var other = new FirstOperatorBootstrapRequest("https://issuer.example.test", "subject-1", UUID.randomUUID());

        assertThat(FirstOperatorRequestFingerprint.of(other)).matches("[0-9a-f]{96}").isNotEqualTo(KNOWN_VECTOR);
    }
}
