package io.github.piresrenan.orderhub.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;

/**
 * Why: the structured log drops exception messages, and with them the reason of a refusal to start (#73).
 * Covers: which exceptions of a cause chain give their text to the failure report.
 * Prevents: a refusal without its reason, and the text of a library, which may quote a value, in the log.
 */
class StartupRefusalAnalyzerTest {

    private final StartupRefusalAnalyzer analyzer = new StartupRefusalAnalyzer();

    @Test
    void aRefusalOfTheServiceInsideAFrameworkExceptionIsReportedWithItsOrigin() {
        var refusal = new IllegalStateException("synthetic.setting must be set");
        var origin = refusal.getStackTrace()[0];

        var analysis = analyzer.analyze(fromALibrary(new BeanCreationException("library-value", refusal)));

        assertThat(analysis.getDescription()).isEqualTo("synthetic.setting must be set ("
                + StartupRefusalAnalyzerTest.class.getName() + ":" + origin.getLineNumber() + ")");
        assertThat(analysis.getAction()).contains("docs/operations/configuration.md");
    }

    @Test
    void aFailureOfALibraryAloneIsLeftToOtherAnalyzers() {
        var failure = fromALibrary(new IllegalStateException("library-value",
                fromALibrary(new IllegalArgumentException("library-cause-value"))));

        assertThat(analyzer.analyze(failure)).isNull();
    }

    @Test
    void aRefusalThatWrapsALibraryFailureGivesOnlyItsOwnText() {
        var failure = new IllegalStateException("synthetic refusal",
                fromALibrary(new IllegalArgumentException("library-cause-value")));

        assertThat(analyzer.analyze(failure).getDescription()).startsWith("synthetic refusal (")
                .doesNotContain("library-cause-value");
    }

    @Test
    void anExceptionBuiltFromACauseAloneGivesNothingOfTheCause() {
        var failure = new IllegalStateException(fromALibrary(new IllegalArgumentException("library-cause-value")));

        assertThat(analyzer.analyze(failure)).isNull();
    }

    @Test
    void everyRefusalOfTheChainIsReportedFromTheOutsideIn() {
        var failure = new IllegalStateException("outer refusal", new IllegalArgumentException("inner refusal"));

        assertThat(analyzer.analyze(failure).getDescription().lines()).satisfiesExactly(
                line -> assertThat(line).startsWith("outer refusal ("),
                line -> assertThat(line).startsWith("inner refusal ("));
    }

    private static <T extends Throwable> T fromALibrary(T failure) {
        failure.setStackTrace(new StackTraceElement[] {
                new StackTraceElement("org.example.library.Client", "connect", "Client.java", 7)});
        return failure;
    }
}
