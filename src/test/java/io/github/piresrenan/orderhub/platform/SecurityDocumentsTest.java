package io.github.piresrenan.orderhub.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Why: a security document that points at a test that does not exist, or that overstates what the product is, is
 * worse than none.
 * Scenario: the Markdown of {@code docs/security}, the repository policy files and the example environment file.
 * Covers: every control of the threat model naming a test that exists, every repository path in the security pages
 * existing, the example file holding no password, and the wording of the cryptographic profile.
 * Prevents: stale references, a committed password and a claim of certification.
 */
class SecurityDocumentsTest {

    private static final Path THREAT_MODEL = Path.of("docs/security/threat-model.md");
    private static final Pattern CITATION = Pattern.compile("`([^`#\\s]+\\.java)#([A-Za-z0-9_]+)`");
    private static final Pattern REPOSITORY_PATH =
            Pattern.compile("`((?:src|docs|infra|scripts|\\.github)/[A-Za-z0-9_./\\-]+)(?:#[A-Za-z0-9_]+)?`");

    @Test
    void everyControlOfTheThreatModelNamesATestThatExists() throws IOException {
        var rows = Files.readAllLines(THREAT_MODEL).stream().filter(line -> line.matches("\\| T\\d+ .*")).toList();

        assertThat(rows).as("threats listed").hasSizeGreaterThanOrEqualTo(20);
        for (var row : rows) {
            var matcher = CITATION.matcher(row);
            var cited = 0;
            while (matcher.find()) {
                cited++;
                var file = Path.of(matcher.group(1));
                assertThat(file).as("test file cited by %s", row.substring(0, row.indexOf('|', 2))).exists();
                assertThat(Files.readString(file))
                        .as("method %s of %s", matcher.group(2), file)
                        .containsPattern("void " + matcher.group(2) + "\\(");
            }
            assertThat(cited).as("tests cited by %s", row.substring(0, row.indexOf('|', 2))).isPositive();
        }
    }

    @Test
    void theThreatModelDrawsItsBoundariesAndStatesWhatRemainsOfEveryThreat() throws IOException {
        // Why: a list of controls without what they leave open reads as if nothing were left.
        // Covers: the diagram, one section per boundary it numbers, and the last column of every row.
        // Prevents: a new threat without its remaining risk, and a boundary drawn but not analysed.
        var page = Files.readString(THREAT_MODEL).replace("\r\n", "\n");

        assertThat(page).contains("```mermaid\n");
        for (var boundary = 1; boundary <= 5; boundary++) {
            assertThat(page).contains("\"" + boundary + ". ").containsPattern("(?m)^### " + boundary + "\\. ");
        }
        for (var row : page.lines().filter(line -> line.matches("\\| T\\d+ .*")).toList()) {
            var cells = row.substring(1, row.lastIndexOf('|')).split(" \\| ", -1);
            assertThat(cells).as("cells of %s", cells[0]).hasSize(5);
            assertThat(cells[4].strip()).as("remaining risk of %s", cells[0]).hasSizeGreaterThan(20);
        }
    }

    @Test
    void everyRepositoryPathNamedInTheSecurityPagesExists() throws IOException {
        var pages = new ArrayList<Path>();
        try (Stream<Path> files = Files.list(Path.of("docs/security"))) {
            files.filter(file -> file.toString().endsWith(".md")).forEach(pages::add);
        }
        assertThat(pages).contains(THREAT_MODEL);
        for (var page : pages) {
            var matcher = REPOSITORY_PATH.matcher(Files.readString(page));
            while (matcher.find()) {
                var named = matcher.group(1);
                if (named.contains("<") || named.contains("*")) {
                    continue;
                }
                assertThat(Path.of(named)).as("%s names %s", page, named).exists();
            }
        }
    }

    @Test
    void theExampleEnvironmentFileCarriesNoPassword() throws IOException {
        var filled = Files.readAllLines(Path.of(".env.example")).stream()
                .filter(line -> line.matches("[A-Z0-9_]*(PASSWORD|SECRET|PRIVATE_KEY|API_KEY)[A-Z0-9_]*=.+"))
                .toList();

        assertThat(filled).isEmpty();
    }

    @Test
    void theRequiredCheckScansTheWholeHistoryForSecrets() throws IOException {
        // Why: a secret stays in the history after the file is cleaned, so the scan reads every commit.
        // Covers: the step inside the required ci-build job, a checkout with the history, a pinned program and a
        // redacted output.
        // Prevents: a page that promises a scan nobody runs.
        var workflow = Files.readString(Path.of(".github/workflows/ci.yml")).replace("\r\n", "\n");

        assertThat(workflow).contains("fetch-depth: 0", "GITLEAKS_LINUX_X64_ARCHIVE_SHA256: ",
                "gitleaks git --redact --no-banner --exit-code 1 .");
    }

    @Test
    void theCryptographicProfileIsAlignedNeverCertified() throws IOException {
        var texts = new ArrayList<Path>();
        try (Stream<Path> files = Stream.concat(Files.walk(Path.of("docs")), Stream.of(Path.of("README.md")))) {
            files.filter(file -> file.toString().endsWith(".md")).forEach(texts::add);
        }
        var claim = Pattern.compile(
                "(?i)(CNSA[^.\\n]*\\b(certified|approved|accredited|compliant|compliance)\\b"
                        + "|\\b(certified|approved|accredited|compliant)\\b[^.\\n]*CNSA)");
        var mentions = new ArrayList<String>();
        var claims = new ArrayList<String>();
        for (var text : texts) {
            var content = Files.readString(text);
            if (content.contains("CNSA")) {
                mentions.add(text.toString());
                assertThat(content).as("%s", text).containsPattern("aligned with (the NSA )?CNSA 2\\.0");
            }
            var matcher = claim.matcher(content);
            while (matcher.find()) {
                claims.add(text + ": " + matcher.group());
            }
        }

        assertThat(mentions).as("pages that mention CNSA").isNotEmpty();
        assertThat(claims).isEmpty();
    }

    @Test
    void theThreatModelListsTheKnownLimitsItDependsOn() throws IOException {
        var content = Files.readString(THREAT_MODEL);

        assertThat(content)
                .contains("Separation of duties does not exist in 1.0.0")
                .contains("rate limit")
                .contains("JDK-8381641");
        assertThat(List.of(Files.readString(Path.of("docs/security/README.md"))))
                .allSatisfy(readme -> assertThat(readme).contains("threat-model.md"));
    }

    @Test
    void theSecurityPolicyNamesThePrivateReportingChannelAndOnlyLinksFilesThatExist() throws IOException {
        var policy = Path.of("SECURITY.md");
        assertThat(policy).exists();
        var content = Files.readString(policy);

        assertThat(content)
                .contains("private vulnerability reporting")
                .contains("https://github.com/PiresRenan/OrderHub/security/advisories/new")
                .contains("Do not open a public issue")
                .contains("within 5 business days")
                .contains("within 10 business days")
                .containsPattern("aligned with CNSA 2\\.0")
                .doesNotContainPattern("(?i)\\b(certified|approved)\\b");
        var links = Pattern.compile("\\]\\(((?:docs)/[^)#]+)(?:#[^)]*)?\\)").matcher(content);
        var linked = 0;
        while (links.find()) {
            linked++;
            assertThat(Path.of(links.group(1))).as("SECURITY.md links %s", links.group(1)).exists();
        }
        assertThat(linked).isGreaterThanOrEqualTo(2);
    }
}
