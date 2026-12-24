package io.github.piresrenan.orderhub.administration.web;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The one rule for an identifier the client chooses for a resource it creates (ADR-0024).
 *
 * <p>The text must be the canonical 36-character RFC 9562 form, of version 4 (random) or 7 (time-ordered random)
 * and of the RFC 9562 variant. Hexadecimal digits may use either case. The nil and max UUIDs, the short forms
 * {@link UUID#fromString(String)} would accept and every other version are refused with
 * {@link IllegalArgumentException}, which the administration handlers answer as 400.</p>
 */
public final class ClientChosenIdentifier {

    private static final Pattern CANONICAL = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[47][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}");

    private ClientChosenIdentifier() {
    }

    /**
     * Parses a client-chosen identifier.
     *
     * @param text the path or body text
     * @return the identifier
     * @throws IllegalArgumentException when the text is not a canonical version 4 or 7 UUID of the RFC variant
     */
    public static UUID parse(String text) {
        if (text == null || !CANONICAL.matcher(text).matches()) {
            throw new IllegalArgumentException("Invalid client-chosen identifier");
        }
        return UUID.fromString(text);
    }
}
