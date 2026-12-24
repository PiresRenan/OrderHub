package io.github.piresrenan.orderhub.catalog.domain.model;

import java.util.Currency;
import java.util.Locale;

/**
 * Exact monetary value represented in currency minor units.
 */
public record Money(
        String currencyCode,
        long minorUnits) {

    /**
     * Largest integer (2^53 - 1) that every JSON client reads back exactly.
     */
    public static final long MAX_EXACT_JSON_INTEGER = 9_007_199_254_740_991L;

    public Money {

        if (currencyCode == null) {
            throw new IllegalArgumentException(
                    "Money currency code is required");
        }

        if (
                currencyCode.length() != 3
                || !currencyCode.equals(currencyCode.toUpperCase(Locale.ROOT))
                || !currencyCode.matches("[A-Z]{3}")) {

            throw new IllegalArgumentException(
                    "Money currency code must use canonical ISO 4217 uppercase representation");
        }

        try {
            Currency.getInstance(currencyCode);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "Money currency code must be a recognized ISO 4217 currency",
                    exception);
        }

        if (minorUnits < 0) {
            throw new IllegalArgumentException(
                    "Money minor units must not be negative");
        }

        if (minorUnits > MAX_EXACT_JSON_INTEGER) {
            throw new IllegalArgumentException(
                    "Money minor units must not exceed the largest exact JSON integer");
        }
    }

    public static Money of(
            String currencyCode,
            long minorUnits) {

        return new Money(
                currencyCode,
                minorUnits);
    }
}