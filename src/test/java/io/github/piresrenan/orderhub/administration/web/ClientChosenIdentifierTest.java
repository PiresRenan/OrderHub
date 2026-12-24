package io.github.piresrenan.orderhub.administration.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * Why: the identifier a client chooses for a resource is its retry identity, so one rule must decide which texts
 * are acceptable (ADR-0024).
 * Covers: versions 4 and 7 in both letter cases, every other version, the nil and max UUIDs, a foreign variant,
 * the short forms the JDK parser tolerates, and null.
 * Expected: only the canonical 36-character form of version 4 or 7 with the RFC 9562 variant is accepted.
 * Prevents: a time-based or name-based identifier, or a short form, becoming a resource identity.
 */
class ClientChosenIdentifierTest {

    @Test
    void acceptsCanonicalVersionFourAndSevenInEitherCase() {
        var four = "3f2b8c1e-5a4d-4c3b-9e8f-1a2b3c4d5e6f";
        var seven = "0197a1b2-c3d4-7e5f-8a6b-7c8d9e0f1a2b";

        assertThat(ClientChosenIdentifier.parse(four)).isEqualTo(UUID.fromString(four));
        assertThat(ClientChosenIdentifier.parse(seven)).isEqualTo(UUID.fromString(seven));
        assertThat(ClientChosenIdentifier.parse(four.toUpperCase(java.util.Locale.ROOT))).isEqualTo(UUID.fromString(four));
    }

    @Test
    void refusesEveryOtherVersionVariantAndShape() {
        var refused = new String[] {
            "3f2b8c1e-5a4d-1c3b-9e8f-1a2b3c4d5e6f", "3f2b8c1e-5a4d-2c3b-9e8f-1a2b3c4d5e6f",
            "3f2b8c1e-5a4d-3c3b-9e8f-1a2b3c4d5e6f", "3f2b8c1e-5a4d-5c3b-9e8f-1a2b3c4d5e6f",
            "3f2b8c1e-5a4d-6c3b-9e8f-1a2b3c4d5e6f", "3f2b8c1e-5a4d-8c3b-9e8f-1a2b3c4d5e6f",
            "00000000-0000-0000-0000-000000000000", "ffffffff-ffff-ffff-ffff-ffffffffffff",
            "3f2b8c1e-5a4d-4c3b-7e8f-1a2b3c4d5e6f", "3f2b8c1e-5a4d-4c3b-ce8f-1a2b3c4d5e6f",
            "1-1-4-8-1", "3f2b8c1e5a4d4c3b9e8f1a2b3c4d5e6f", "{3f2b8c1e-5a4d-4c3b-9e8f-1a2b3c4d5e6f}",
            " 3f2b8c1e-5a4d-4c3b-9e8f-1a2b3c4d5e6f", "3f2b8c1e-5a4d-4c3b-9e8f-1a2b3c4d5e6f ", "", "not-a-uuid"
        };
        for (var text : refused) {
            assertThatThrownBy(() -> ClientChosenIdentifier.parse(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> ClientChosenIdentifier.parse(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
