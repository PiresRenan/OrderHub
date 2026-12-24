package io.github.piresrenan.orderhub.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Why: a client branches on the {@code code} of a problem document, so the list it reads must be the list the code
 * produces.
 * Covers: every code that the exception handlers, the security entry points and the body-size filter write, against
 * the rows of {@code docs/api/errors.md}, in both directions.
 * Prevents: a code added, renamed or removed without its documentation (#72).
 */
class ErrorCodesDocumentTest {

    private static final Path SOURCES = Path.of("src/main/java");

    @Test
    void theDocumentedCodesAreExactlyTheCodesOfTheCode() throws Exception {
        var documented = new TreeSet<String>();
        var lines = Files.readAllLines(Path.of("docs/api/errors.md"));
        var row = Pattern.compile("^\\| `([A-Za-z_-]+)` \\| `([a-z-]+)` \\|");
        for (var line : lines) {
            var matcher = row.matcher(line);
            if (matcher.find()) {
                documented.add(matcher.group(1));
            }
        }

        assertThat(documented).containsExactlyInAnyOrderElementsOf(produced());
    }

    @Test
    void everyTypeOfTheCodeIsDocumented() throws Exception {
        var text = Files.readString(Path.of("docs/api/errors.md"));
        var types = new TreeSet<String>();
        for (var source : sources()) {
            var matcher = Pattern.compile("urn:orderhub:problem:([a-z][a-z0-9-]+)").matcher(source);
            while (matcher.find()) {
                types.add(matcher.group(1));
            }
            var call = Pattern.compile("problem\\(\\s*status,\\s*\"([a-z-]+)\"").matcher(source);
            while (call.find()) {
                types.add(call.group(1));
            }
        }

        for (var type : types) {
            assertThat(text).as("type %s", type).contains("`" + type + "`");
        }
    }

    private static Set<String> produced() throws Exception {
        var codes = new TreeSet<String>();
        for (var source : sources()) {
            // Security answers written as JSON text.
            var json = Pattern.compile("\\\\\"code\\\\\":\\\\\"([^\\\\]+)\\\\\"").matcher(source);
            while (json.find()) {
                codes.add(json.group(1));
            }
            // Handlers that put the code in the type as well: problem(status, "code", ...) and code = "...".
            var kebab = Pattern.compile("(?:problem\\([^\"\\n]*|code\\s*=\\s*)\"([a-z][a-z0-9-]+)\"").matcher(source);
            while (kebab.find()) {
                codes.add(kebab.group(1));
            }
            // The orders handler uses upper case codes; the body-size filter writes its own as JSON text.
            if (source.contains("@RestControllerAdvice")) {
                var upper = Pattern.compile("\"([A-Z][A-Z0-9_]{3,})\"\\s*[);]").matcher(source);
                while (upper.find()) {
                    codes.add(upper.group(1));
                }
            }
        }
        // The inventory codes are built from the failure reason.
        codes.remove("inventory-");
        codes.addAll(Set.of("inventory-access-denied", "inventory-target-unavailable", "inventory-conflict",
                "inventory-quantity-conflict", "inventory-technical"));
        codes.add("TEMPORARILY_UNAVAILABLE");
        return codes;
    }

    private static java.util.List<String> sources() throws Exception {
        try (Stream<Path> files = Files.walk(SOURCES)) {
            return files.filter(path -> path.toString().endsWith(".java")).map(path -> {
                try {
                    return Files.readString(path);
                } catch (java.io.IOException exception) {
                    throw new java.io.UncheckedIOException(exception);
                }
            }).collect(Collectors.toList());
        }
    }
}
