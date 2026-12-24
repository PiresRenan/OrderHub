package io.github.piresrenan.orderhub.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;

/**
 * Why: a security test that accepts a set of statuses passes when the system answers the wrong one of them, and an
 * authorization test must know exactly which refusal the contract promises.
 * Covers: the sources of the security and end-to-end tests.
 * Prevents: an assertion of the form "status is one of" on a security outcome.
 */
class SecurityTestsNameOneStatusTest {

    private static final String SET_ASSERTION = "." + "isIn(";

    @Test
    void noSecurityTestAcceptsASetOfStatuses() throws IOException {
        var offenders = new ArrayList<String>();
        for (var directory : new String[] {"security", "development"}) {
            var root = Path.of("src", "test", "java", "io", "github", "piresrenan", "orderhub", directory);
            try (var files = Files.walk(root)) {
                for (var file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    var lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                    for (var index = 0; index < lines.size(); index++) {
                        if (lines.get(index).contains(SET_ASSERTION)) {
                            offenders.add(file.getFileName() + ":" + (index + 1));
                        }
                    }
                }
            }
        }
        assertThat(offenders).as("assertions of a set of values in security tests").isEmpty();
    }
}
