package io.github.piresrenan.orderhub.catalog.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

/** Why: the HTTP boundary must refuse prices no JSON client reads exactly; Covers: request bean validation. */
class CatalogPriceRequestLimitTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void minorUnitsAreBoundedByTheLargestExactJsonInteger() {
        var ok = new CatalogAdministrationController.PriceRequest(BigDecimal.ZERO, new BigDecimal("9007199254740991"));
        var over = new CatalogAdministrationController.PriceRequest(BigDecimal.ZERO, new BigDecimal("9007199254740992"));

        assertThat(VALIDATOR.validate(ok)).isEmpty();
        assertThat(VALIDATOR.validate(over)).extracting(v -> v.getPropertyPath().toString()).containsExactly("minorUnits");
    }
}
