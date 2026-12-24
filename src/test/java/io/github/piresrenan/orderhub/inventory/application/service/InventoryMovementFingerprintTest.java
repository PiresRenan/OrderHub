package io.github.piresrenan.orderhub.inventory.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.github.piresrenan.orderhub.inventory.domain.model.InventoryMovement;
import io.github.piresrenan.orderhub.inventory.domain.model.InventoryMovementType;

/**
 * Why: the movement fingerprint is the retry identity of a stock movement and moves to SHA-384 as version 2 (#68).
 * Scenario: one fixed movement.
 * Covers: the exact 96-character lowercase hex value, computed independently of the production code over the version-2
 * canonical bytes; the retry-varying fields (correlation, time) do not change it.
 * Prevents: a fingerprint that silently stays SHA-256 or keeps encoding version 1.
 */
class InventoryMovementFingerprintTest {

    private static final String KNOWN_VERSION_2_VECTOR = "3e4dfe85e0e6986c2679fdfa32036afa2bd8da1aad9900b5037fd29d44f7275c"
            + "820ca77815fe25ebcf06e90b3381ed66";

    @Test
    void producesTheKnownSha384VersionTwoValue() {
        var movement = movement(UUID.randomUUID(), Instant.parse("2026-01-01T00:00:00Z"));

        assertThat(InventoryMovementFingerprint.from(movement)).matches("[0-9a-f]{96}").isEqualTo(KNOWN_VERSION_2_VECTOR);
    }

    @Test
    void doesNotDependOnCorrelationOrServerTime() {
        assertThat(InventoryMovementFingerprint.from(movement(UUID.randomUUID(), Instant.parse("2027-05-05T05:05:05Z"))))
                .isEqualTo(KNOWN_VERSION_2_VECTOR);
    }

    private static InventoryMovement movement(UUID correlation, Instant occurredAt) {
        return new InventoryMovement(UUID.fromString("11111111-1111-4111-8111-111111111111"),
                UUID.randomUUID(), UUID.fromString("22222222-2222-4222-8222-222222222222"),
                UUID.fromString("33333333-3333-4333-8333-333333333333"), InventoryMovementType.RECEIPT, 7, "DELIVERY",
                correlation, occurredAt);
    }
}
