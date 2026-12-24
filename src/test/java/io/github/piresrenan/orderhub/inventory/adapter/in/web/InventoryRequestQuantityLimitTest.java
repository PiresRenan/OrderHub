package io.github.piresrenan.orderhub.inventory.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

/** Why: the HTTP boundary must refuse quantities no JSON client reads exactly; Covers: request bean validation. */
class InventoryRequestQuantityLimitTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
    private static final BigDecimal LIMIT = new BigDecimal("9007199254740991");
    private static final BigDecimal OVER = new BigDecimal("9007199254740992");

    @Test
    void receiptQuantityIsBoundedByTheLargestExactJsonInteger() {
        var ok = new InventoryAdministrationController.ReceiptRequest(UUID.randomUUID(), UUID.randomUUID(), LIMIT, "RECEIPT");
        var over = new InventoryAdministrationController.ReceiptRequest(UUID.randomUUID(), UUID.randomUUID(), OVER, "RECEIPT");

        assertThat(VALIDATOR.validate(ok)).isEmpty();
        assertThat(VALIDATOR.validate(over)).extracting(v -> v.getPropertyPath().toString()).containsExactly("quantity");
    }

    @Test
    void adjustmentDeltaIsBoundedByTheLargestExactJsonInteger() {
        var ok = new InventoryAdministrationController.AdjustmentRequest(UUID.randomUUID(), UUID.randomUUID(), LIMIT, "COUNT_CORRECTION");
        var over = new InventoryAdministrationController.AdjustmentRequest(UUID.randomUUID(), UUID.randomUUID(), OVER, "COUNT_CORRECTION");
        var under = new InventoryAdministrationController.AdjustmentRequest(UUID.randomUUID(), UUID.randomUUID(), OVER.negate(), "COUNT_CORRECTION");

        assertThat(VALIDATOR.validate(ok)).isEmpty();
        assertThat(VALIDATOR.validate(over)).extracting(v -> v.getPropertyPath().toString()).containsExactly("delta");
        assertThat(VALIDATOR.validate(under)).extracting(v -> v.getPropertyPath().toString()).containsExactly("delta");
    }

    @Test
    void safetyStockFieldsAreBoundedByTheLargestExactJsonInteger() {
        var ok = new InventoryAdministrationController.SafetyRequest(LIMIT, LIMIT, "THRESHOLD_CHANGE");
        var over = new InventoryAdministrationController.SafetyRequest(OVER, OVER, "THRESHOLD_CHANGE");

        assertThat(VALIDATOR.validate(ok)).isEmpty();
        assertThat(VALIDATOR.validate(over)).extracting(v -> v.getPropertyPath().toString())
                .containsExactlyInAnyOrder("expectedSafetyStock", "safetyStock");
    }
}
