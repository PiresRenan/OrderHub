package io.github.piresrenan.orderhub.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Why: every digest OrderHub computes is SHA-384, so a new SHA-256, SHA-1 or MD5 in the sources is a mistake or a
 * decision that has to be written down here (#68).
 * Scenario: every text file under src/main is read.
 * Covers: no mention of SHA-256, SHA-1 or MD5 outside a closed list of files, each with the reason it stays; and no
 * entry of that list that has stopped mentioning one.
 * Prevents: a digest of the retired algorithm creeping back, and an exception that outlives its reason.
 */
class DigestAlgorithmPolicyTest {

    private static final Pattern RETIRED = Pattern.compile("(?i)sha[-_]?256|\\bsha[-_]?1\\b|\\bmd5\\b");

    /** Closed list: path under src/main, with the reason it stays. */
    private static final Map<String, String> EXCEPTIONS = Map.of(
            "java/io/github/piresrenan/orderhub/users/adapter/out/persistence/postgresql/"
                    + "PostgreSqlExternalIdentitySerializationCoordinator.java",
            "Derives the key of a PostgreSQL advisory lock from an issuer and subject. It protects no secret and is "
                    + "not stored or compared, and changing it would make a new and an old node take different locks "
                    + "for the same identity during a rollout.",
            "resources/db/migration/V37__establish_staff_provisioning_intent.sql",
            "Comment in an accepted migration; its bytes are frozen by a checksum and cannot change.",
            "resources/db/migration/V46__establish_first_operator_bootstrap.sql",
            "Comment in an accepted migration; its bytes are frozen by a checksum and cannot change.");

    @Test
    void noRetiredDigestAlgorithmOutsideTheClosedList() throws IOException {
        var found = new TreeMap<String, String>();
        var root = Path.of("src", "main");
        try (Stream<Path> files = Files.walk(root)) {
            for (var file : files.filter(Files::isRegularFile).toList()) {
                var text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                var matcher = RETIRED.matcher(text);
                if (matcher.find()) {
                    found.put(root.relativize(file).toString().replace('\\', '/'), matcher.group());
                }
            }
        }

        assertThat(found.keySet()).as("files that mention a retired digest algorithm: %s", found)
                .containsExactlyInAnyOrderElementsOf(EXCEPTIONS.keySet());
        assertThat(EXCEPTIONS.values()).allSatisfy(reason -> assertThat(reason).hasSizeGreaterThan(30));
    }
}
