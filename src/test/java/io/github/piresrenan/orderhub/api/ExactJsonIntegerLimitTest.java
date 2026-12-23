package io.github.piresrenan.orderhub.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import io.github.piresrenan.orderhub.catalog.domain.model.Money;
import io.github.piresrenan.orderhub.inventory.domain.model.InventoryPosition;

/** Why: price and stock share one wire promise; Covers: both domain limits; Prevents: one drifting alone. */
class ExactJsonIntegerLimitTest {

    @Test
    void catalogAndInventoryDeclareTheSameLargestExactJsonInteger() throws Exception {

        var money = Money.class.getField("MAX_EXACT_JSON_INTEGER").getLong(null);
        var inventory = InventoryPosition.class.getField("MAX_EXACT_JSON_INTEGER").getLong(null);

        assertThat(money).isEqualTo(9_007_199_254_740_991L);
        assertThat(inventory).isEqualTo(money);
    }
}
