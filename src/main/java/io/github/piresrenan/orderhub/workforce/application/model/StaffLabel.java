package io.github.piresrenan.orderhub.workforce.application.model;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * The rule of the optional label by which a Tenant recognises a Staff member (ADR-0027): only letters, marks,
 * ASCII digits and a short punctuation list. The database alone refuses controls, signs, invisible and direction
 * characters. Refusals never repeat the refused value.
 */
public final class StaffLabel {

    private static final Pattern ALLOWED = Pattern.compile("[\\p{L}\\p{M}0-9 .,'\u2019()-]+");
    private static final int MAX_CODE_POINTS = 80;
    private static final int MAX_DIGITS = 4;

    private StaffLabel() {
    }

    /** Returns the value unchanged when it is absent or valid; it is never trimmed or normalized here. */
    public static String requireValid(String label) {
        if (label == null) {
            return null;
        }
        if (!ALLOWED.matcher(label).matches() || label.codePointCount(0, label.length()) > MAX_CODE_POINTS
                || label.startsWith(" ") || label.endsWith(" ") || label.contains("  ")
                || !Normalizer.isNormalized(label, Normalizer.Form.NFC)
                || label.chars().filter(character -> character >= '0' && character <= '9').count() > MAX_DIGITS) {
            throw new IllegalArgumentException("Staff label is not acceptable");
        }
        return label;
    }
}
