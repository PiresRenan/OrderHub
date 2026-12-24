package io.github.piresrenan.orderhub.catalog.application.port.in;

/**
 * Signals that a Category mutation would make the hierarchy deeper than the maximum depth.
 *
 * <p>The message does not reveal which Category was involved.</p>
 */
public final class CategoryDepthExceededException
        extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** Deepest hierarchy accepted, counting the root as level one. */
    public static final int MAXIMUM_DEPTH = 10;

    public CategoryDepthExceededException() {
        super("Category hierarchy is deeper than " + MAXIMUM_DEPTH + " levels.");
    }
}
