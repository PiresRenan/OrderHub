package io.github.piresrenan.orderhub.catalog.domain.model;

/**
 * Unicode-aware blank-text rules shared by the Catalog domain models.
 *
 * <p>Java's {@link String#isBlank()} follows {@link Character#isWhitespace(int)} only. Catalog text also treats
 * every Unicode space separator, such as the no-break space, as blank, so the rule lives in one place.</p>
 */
final class UnicodeText {

    private UnicodeText() {
    }

    /**
     * Tells whether a text has no character other than whitespace or space separators.
     *
     * @param value non-null text
     * @return true when every code point is whitespace, or when the text is empty
     */
    static boolean isBlank(String value) {

        return value.codePoints()
                .allMatch(UnicodeText::isWhitespace);
    }

    /**
     * Tells whether a code point is whitespace or a Unicode space separator.
     *
     * @param codePoint the code point
     * @return true for whitespace and space separators
     */
    static boolean isWhitespace(int codePoint) {

        return Character.isWhitespace(codePoint)
                || Character.isSpaceChar(codePoint);
    }
}
