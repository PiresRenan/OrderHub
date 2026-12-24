package io.github.piresrenan.orderhub.inventory.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class InventoryMovementTest {

    private static final long LIMIT = 9_007_199_254_740_991L;

    private static InventoryMovement movement(InventoryMovementType type, long delta) {
        return new InventoryMovement(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), type, delta, "COUNT_CORRECTION", UUID.randomUUID(), Instant.EPOCH);
    }

    @Test
    void acceptsDeltasAtTheLargestExactJsonInteger() {

        assertThat(movement(InventoryMovementType.RECEIPT, LIMIT).delta()).isEqualTo(LIMIT);
        assertThat(movement(InventoryMovementType.ADJUSTMENT, -LIMIT).delta()).isEqualTo(-LIMIT);
    }

    @Test
    void rejectsDeltasBeyondTheLargestExactJsonInteger() {

        assertThatThrownBy(() -> movement(InventoryMovementType.RECEIPT, LIMIT + 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Inventory movement delta is invalid");
        assertThatThrownBy(() -> movement(InventoryMovementType.ADJUSTMENT, -LIMIT - 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Inventory movement delta is invalid");
    }
}
