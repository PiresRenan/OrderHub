package io.github.piresrenan.orderhub.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import io.github.piresrenan.orderhub.support.PostgreSqlTestConfiguration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Why: the HTTP contract is a published artifact; every change must be deliberate and visible in review.
 * Covers: the committed canonical copy of the generated OpenAPI document and its SHA-384 digest.
 * Prevents: silent contract drift, hand-edited copies and a digest that no longer describes the document.
 *
 * <p>To accept an intended change, regenerate both files (never in CI):
 * {@code ./mvnw -Dtest=OpenApiSnapshotTest -Dcontract.regenerate=true test}.
 */
@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Import(PostgreSqlTestConfiguration.class)
@TestPropertySource(properties = {"orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256"})
class OpenApiSnapshotTest {

    private static final Path SNAPSHOT = Path.of("docs", "api", "openapi.snapshot.json");
    private static final Path DIGEST = Path.of("src", "main", "resources", "contract", "openapi.digest");
    private static final String REGENERATE_COMMAND = "./mvnw -Dtest=OpenApiSnapshotTest -Dcontract.regenerate=true test";
    private static final String DIGEST_FIELD = "x-contract-digest";
    private static final Pattern DIGEST_FILE = Pattern.compile("sha384:[0-9a-f]{96}\\n");
    private static final int MAX_LISTED_PATHS = 20;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Autowired MockMvc mvc;

    @Test
    void generatedDocumentMatchesTheCommittedCopyAndDigest() throws Exception {
        var generated = generated();

        if (Boolean.getBoolean("contract.regenerate")) {
            regenerate(generated, SNAPSHOT, DIGEST, System.getenv());
            return;
        }

        assertThat(SNAPSHOT).as("committed copy of the contract").isRegularFile();
        assertThat(DIGEST).as("committed contract digest").isRegularFile();
        var problem = verify(generated,
                Files.readString(SNAPSHOT, StandardCharsets.UTF_8),
                Files.readString(DIGEST, StandardCharsets.UTF_8));
        if (problem != null) {
            throw new AssertionError(problem);
        }
    }

    @Test
    void generatorGivesTheSameBytesTwice() throws Exception {
        var first = canonical(generated()).getBytes(StandardCharsets.UTF_8);
        var second = canonical(generated()).getBytes(StandardCharsets.UTF_8);

        assertThat(second).isEqualTo(first);
    }

    @Test
    void canonicalFormSortsKeysIndentsWithTwoSpacesUsesLfAndEndsWithOneNewline() throws Exception {
        var document = MAPPER.readTree("{\"b\":[1,{\"z\":\"é\",\"a\":[]}],\"a\":{}}");

        assertThat(canonical(document)).isEqualTo("""
                {
                  "a": {},
                  "b": [
                    1,
                    {
                      "a": [],
                      "z": "é"
                    }
                  ]
                }
                """);
    }

    @Test
    void aFieldThatChangesTypeIsReportedWithItsPath() throws Exception {
        var base = consistent(generated());
        var changed = base.deepCopy();
        ((ObjectNode) changed.at("/components/schemas/ProblemDetail/properties/status")).put("type", "string");

        var problem = verify(changed, canonical(base), digestOf(changed));

        assertThat(problem)
                .contains("changed /components/schemas/ProblemDetail/properties/status/type")
                .contains(REGENERATE_COMMAND);
    }

    @Test
    void aNewFieldIsReportedWithItsPath() throws Exception {
        var base = consistent(generated());
        var extended = base.deepCopy();
        ((ObjectNode) extended.at("/components/schemas/ProblemDetail/properties")).putObject("zzNewField").put("type", "string");

        var problem = verify(extended, canonical(base), digestOf(extended));

        assertThat(problem)
                .contains("added /components/schemas/ProblemDetail/properties/zzNewField")
                .contains(REGENERATE_COMMAND);
    }

    @Test
    void aRemovedFieldIsReportedWithItsPath() throws Exception {
        var base = consistent(generated());
        var reduced = base.deepCopy();
        ((ObjectNode) reduced.at("/components/schemas/ProblemDetail/properties")).remove("status");

        var problem = verify(reduced, canonical(base), digestOf(reduced));

        assertThat(problem).contains("removed /components/schemas/ProblemDetail/properties/status");
    }

    @Test
    void aWrongDigestIsReportedWithItsPath() throws Exception {
        var base = consistent(generated());
        var wrong = "sha384:" + "0".repeat(96) + "\n";

        var problem = verify(base, canonical(base), wrong);

        assertThat(problem).contains("changed /info/x-contract-digest").contains("openapi.digest");
    }

    @Test
    void aDigestFieldThatDoesNotDescribeTheContentIsReported() throws Exception {
        var base = consistent(generated());
        var forged = base.deepCopy();
        ((ObjectNode) forged.get("info")).put(DIGEST_FIELD, "sha384:" + "0".repeat(96));

        var problem = verify(forged, canonical(forged), digestOf(base) + "\n");

        assertThat(problem).contains("changed /info/x-contract-digest");
    }

    @Test
    void aMalformedDigestFileIsReported() throws Exception {
        var base = consistent(generated());

        assertThat(verify(base, canonical(base), digestOf(base))).contains("openapi.digest");
        assertThat(verify(base, canonical(base), "md5:abc\n")).contains("openapi.digest");
    }

    @Test
    void aCopyThatIsNotCanonicalIsReported() throws Exception {
        var base = consistent(generated());
        var crlf = canonical(base).replace("\n", "\r\n");

        assertThat(verify(base, crlf, digestOf(base) + "\n")).contains("not in canonical form");
    }

    @Test
    void theMessageListsAtMostTwentyPaths() throws Exception {
        var base = consistent(generated());
        var extended = base.deepCopy();
        var properties = (ObjectNode) extended.at("/components/schemas/ProblemDetail/properties");
        for (var index = 0; index < 25; index++) {
            properties.putObject("zzNew%02d".formatted(index)).put("type", "string");
        }

        var problem = verify(extended, canonical(base), digestOf(extended) + "\n");

        assertThat(problem.lines().filter(line -> line.startsWith("added ")).count()).isEqualTo(MAX_LISTED_PATHS);
        assertThat(problem).contains("and 5 more");
    }

    @Test
    void regenerationWritesBothFilesAndTheResultVerifies(@org.junit.jupiter.api.io.TempDir Path directory) throws Exception {
        var snapshot = directory.resolve("docs").resolve("openapi.snapshot.json");
        var digest = directory.resolve("contract").resolve("openapi.digest");

        regenerate(generated(), snapshot, digest, Map.of());

        var text = Files.readString(snapshot, StandardCharsets.UTF_8);
        assertThat(Files.readString(digest, StandardCharsets.UTF_8)).matches(DIGEST_FILE);
        assertThat(verify(MAPPER.readTree(text), text, Files.readString(digest, StandardCharsets.UTF_8))).isNull();
    }

    @Test
    void regenerationIsRefusedWhenCiIsSet(@org.junit.jupiter.api.io.TempDir Path directory) throws Exception {
        var snapshot = directory.resolve("openapi.snapshot.json");
        var digest = directory.resolve("openapi.digest");
        var generated = generated();

        assertThatThrownBy(() -> regenerate(generated, snapshot, digest, Map.of("CI", "true")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CI");
        assertThat(snapshot).doesNotExist();
        assertThat(digest).doesNotExist();
    }

    private JsonNode generated() throws Exception {
        return MAPPER.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    /** Returns the document with a digest field that really describes its content. */
    private static JsonNode consistent(JsonNode document) {
        var copy = document.deepCopy();
        ((ObjectNode) copy.get("info")).put(DIGEST_FIELD, digestOf(copy));
        return copy;
    }

    /**
     * Canonical text: object keys in order at every level, two-space indentation, LF line ends, UTF-8 text and
     * exactly one final newline. Arrays keep the order in which they were produced.
     */
    static String canonical(JsonNode document) {
        var out = new StringBuilder();
        write(document, out, 0);
        return out.append('\n').toString();
    }

    private static void write(JsonNode node, StringBuilder out, int depth) {
        if (node.isObject()) {
            var keys = new TreeSet<String>(node.propertyNames());
            if (keys.isEmpty()) {
                out.append("{}");
                return;
            }
            out.append("{\n");
            var first = true;
            for (var key : keys) {
                if (!first) {
                    out.append(",\n");
                }
                first = false;
                indent(out, depth + 1);
                out.append(MAPPER.writeValueAsString(key)).append(": ");
                write(node.get(key), out, depth + 1);
            }
            out.append('\n');
            indent(out, depth);
            out.append('}');
        } else if (node.isArray()) {
            if (node.isEmpty()) {
                out.append("[]");
                return;
            }
            out.append("[\n");
            for (var index = 0; index < node.size(); index++) {
                if (index > 0) {
                    out.append(",\n");
                }
                indent(out, depth + 1);
                write(node.get(index), out, depth + 1);
            }
            out.append('\n');
            indent(out, depth);
            out.append(']');
        } else {
            out.append(MAPPER.writeValueAsString(node));
        }
    }

    private static void indent(StringBuilder out, int depth) {
        out.append("  ".repeat(depth));
    }

    /** SHA-384 of the canonical text of the document without {@code info.x-contract-digest}. */
    static String digestOf(JsonNode document) {
        var copy = document.deepCopy();
        if (copy.get("info") instanceof ObjectNode info) {
            info.remove(DIGEST_FIELD);
        }
        try {
            var bytes = MessageDigest.getInstance("SHA-384").digest(canonical(copy).getBytes(StandardCharsets.UTF_8));
            return "sha384:" + HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-384 is required", exception);
        }
    }

    /** Returns null when the document, the committed copy and the digest agree; otherwise the explanation. */
    static String verify(JsonNode generated, String snapshotText, String digestText) {
        var problems = new ArrayList<String>();
        var computed = digestOf(generated);

        if (!DIGEST_FILE.matcher(digestText).matches()) {
            problems.add("src/main/resources/contract/openapi.digest must be one line, sha384:<96 hex digits>, ending in LF");
        } else if (!digestText.strip().equals(computed)) {
            problems.add("changed /info/x-contract-digest: src/main/resources/contract/openapi.digest does not match the document");
        }
        var field = generated.at("/info/" + DIGEST_FIELD);
        if (!field.isString() || !field.asString().equals(computed)) {
            problems.add("changed /info/x-contract-digest: the digest does not match the document content");
        }

        if (!canonical(generated).equals(snapshotText)) {
            JsonNode snapshot = null;
            try {
                snapshot = MAPPER.readTree(snapshotText);
            } catch (RuntimeException exception) {
                problems.add("docs/api/openapi.snapshot.json is not valid JSON");
            }
            if (snapshot != null) {
                var differences = new ArrayList<String>();
                differences(snapshot, generated, "", differences);
                if (differences.isEmpty()) {
                    problems.add("docs/api/openapi.snapshot.json is not in canonical form"
                            + " (key order, indentation, line endings or final newline)");
                }
                problems.addAll(differences.subList(0, Math.min(differences.size(), MAX_LISTED_PATHS)));
                if (differences.size() > MAX_LISTED_PATHS) {
                    problems.add("... and %d more".formatted(differences.size() - MAX_LISTED_PATHS));
                }
            }
        }

        if (problems.isEmpty()) {
            return null;
        }
        return "The generated OpenAPI contract differs from the committed copy:\n"
                + String.join("\n", problems)
                + "\nIf the change is intended, regenerate both files and commit them: " + REGENERATE_COMMAND;
    }

    /** Lists added, removed and changed paths (JSON Pointer); values are never printed. */
    private static void differences(JsonNode expected, JsonNode actual, String path, List<String> out) {
        if (expected.isObject() && actual.isObject()) {
            var keys = new TreeSet<String>(expected.propertyNames());
            keys.addAll(actual.propertyNames());
            for (var key : keys) {
                var child = path + "/" + key.replace("~", "~0").replace("/", "~1");
                if (!expected.has(key)) {
                    out.add("added " + child);
                } else if (!actual.has(key)) {
                    out.add("removed " + child);
                } else {
                    differences(expected.get(key), actual.get(key), child, out);
                }
            }
        } else if (expected.isArray() && actual.isArray()) {
            for (var index = 0; index < Math.max(expected.size(), actual.size()); index++) {
                var child = path + "/" + index;
                if (index >= expected.size()) {
                    out.add("added " + child);
                } else if (index >= actual.size()) {
                    out.add("removed " + child);
                } else {
                    differences(expected.get(index), actual.get(index), child, out);
                }
            }
        } else if (!expected.equals(actual)) {
            out.add("changed " + (path.isEmpty() ? "/" : path));
        }
    }

    /** Writes the copy and the digest resource; refused whenever the CI variable is set. */
    static void regenerate(JsonNode generated, Path snapshot, Path digest, Map<String, String> environment)
            throws IOException {
        if (environment.get("CI") != null) {
            throw new IllegalStateException(
                    "Regenerating the contract is refused when CI is set; regenerate locally and commit both files");
        }
        var value = digestOf(generated);
        var document = generated.deepCopy();
        ((ObjectNode) document.get("info")).put(DIGEST_FIELD, value);
        Files.createDirectories(snapshot.toAbsolutePath().getParent());
        Files.createDirectories(digest.toAbsolutePath().getParent());
        Files.writeString(snapshot, canonical(document), StandardCharsets.UTF_8);
        Files.writeString(digest, value + "\n", StandardCharsets.UTF_8);
    }
}
