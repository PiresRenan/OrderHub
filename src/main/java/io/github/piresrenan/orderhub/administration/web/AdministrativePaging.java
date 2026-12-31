package io.github.piresrenan.orderhub.administration.web;

import java.util.regex.Pattern;

/** The page rules shared by the administrative reads: a size of 1 to 100, 50 when absent, and the code cursor. */
final class AdministrativePaging {

    /** Default page size. */
    static final String DEFAULT_LIMIT = "50";
    /** Largest page size. */
    static final int MAX_LIMIT = 100;
    /** The code cursors that the contract publishes and {@link #afterCode} accepts. */
    static final String CODE_PATTERN = "^[A-Z][A-Z0-9_]{2,63}$";

    private static final Pattern CODE = Pattern.compile(CODE_PATTERN);

    private AdministrativePaging() {
    }

    /**
     * Checks a requested page size.
     *
     * @param limit requested size
     * @return the same size
     * @throws IllegalArgumentException outside 1 to 100
     */
    static int limit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("Invalid page size");
        }
        return limit;
    }

    /**
     * Checks a requested code cursor.
     *
     * @param afterCode requested cursor, or null for the first page
     * @return the same cursor
     * @throws IllegalArgumentException when it is not a whole code
     */
    static String afterCode(String afterCode) {
        if (afterCode != null && !CODE.matcher(afterCode).matches()) {
            throw new IllegalArgumentException("Invalid page cursor");
        }
        return afterCode;
    }
}
