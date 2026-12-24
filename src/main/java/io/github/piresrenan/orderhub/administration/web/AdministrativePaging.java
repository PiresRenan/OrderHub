package io.github.piresrenan.orderhub.administration.web;

/** The page-size rule shared by the administrative reads: 1 to 100, 50 when absent. */
final class AdministrativePaging {

    /** Default page size. */
    static final String DEFAULT_LIMIT = "50";
    /** Largest page size. */
    static final int MAX_LIMIT = 100;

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
}
