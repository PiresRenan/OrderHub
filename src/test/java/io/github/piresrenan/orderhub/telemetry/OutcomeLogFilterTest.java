package io.github.piresrenan.orderhub.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Why: a failure that no handler answers must still give the documented problem and one log line.
 * Covers: an exception that leaves the filter chain, and the stack trace of the structured console.
 * Prevents: a server error page, a second log line or a message with row values (#73).
 */
@ExtendWith(OutputCaptureExtension.class)
class OutcomeLogFilterTest {

    @Test
    void anUnansweredFailureGivesTheUniformProblemAndOneEvent(CapturedOutput output) throws Exception {
        var response = new MockHttpServletResponse();
        FilterChain failing = (request, answer) -> {
            throw new ServletException(new IllegalStateException("synthetic-row-value"));
        };

        new OutcomeLogFilter().doFilter(new MockHttpServletRequest(), response, failing);

        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getContentAsString()).contains("\"code\":\"INTERNAL_ERROR\"")
                .doesNotContain("synthetic-row-value");
        assertThat(List.of(output.getAll().split("ERROR", -1))).hasSize(2);
    }

    @Test
    void theStructuredStackTraceHasClassesAndLinesAndNoMessage() throws Exception {
        var text = new StringBuilder();

        new MessageFreeStackTraces().printStackTrace(
                new IllegalStateException("synthetic-row-value", new IllegalArgumentException("synthetic-cause-value")),
                text);

        assertThat(text).contains("java.lang.IllegalStateException", "java.lang.IllegalArgumentException",
                "OutcomeLogFilterTest.java:").doesNotContain("synthetic-row-value", "synthetic-cause-value");
    }
}
