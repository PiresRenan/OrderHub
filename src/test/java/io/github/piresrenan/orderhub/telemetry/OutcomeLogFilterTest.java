package io.github.piresrenan.orderhub.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;

import org.apache.catalina.connector.ClientAbortException;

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
    void theUniformAnswerKeepsTheSecurityHeadersAndDropsWhatWasHalfWritten() throws Exception {
        var headers = Map.of("X-Content-Type-Options", "nosniff", "X-Frame-Options", "DENY",
                "X-XSS-Protection", "0", "Strict-Transport-Security", "max-age=31536000");
        var response = new MockHttpServletResponse();
        FilterChain failing = (request, answer) -> {
            var http = (HttpServletResponse) answer;
            headers.forEach(http::setHeader);
            http.setHeader("Content-Length", "3");
            http.getOutputStream();
            throw new IllegalStateException("synthetic");
        };

        new OutcomeLogFilter().doFilter(new MockHttpServletRequest(), response, failing);

        headers.forEach((name, value) -> assertThat(response.getHeader(name)).as(name).isEqualTo(value));
        assertThat(response.getHeader("Content-Length")).isNotEqualTo("3");
        assertThat(response.getContentAsString()).isEqualTo(OutcomeLogFilter.BODY);
    }

    @Test
    void aClientThatLeavesIsNotAFailure(CapturedOutput output) throws Exception {
        for (var failure : List.of(new ClientAbortException(), new ServletException(new ClientAbortException()))) {
            var response = new MockHttpServletResponse();
            FilterChain leaving = (request, answer) -> {
                if (failure instanceof ServletException wrapped) {
                    throw wrapped;
                }
                throw (ClientAbortException) failure;
            };

            new OutcomeLogFilter().doFilter(new MockHttpServletRequest(), response, leaving);

            assertThat(response.getContentAsString()).isEmpty();
        }
        var request = new MockHttpServletRequest();
        request.setAttribute(FailureCapture.ATTRIBUTE, new ClientAbortException());
        new OutcomeLogFilter().doFilter(request, new MockHttpServletResponse(),
                (ignored, answer) -> ((HttpServletResponse) answer).setStatus(500));

        assertThat(output.getAll()).doesNotContain("unexpected_failure");
    }

    @Test
    void anOrdinaryInputOutputFailureIsStillAFailure(CapturedOutput output) throws Exception {
        var response = new MockHttpServletResponse();
        FilterChain failing = (request, answer) -> {
            throw new IOException("synthetic");
        };

        new OutcomeLogFilter().doFilter(new MockHttpServletRequest(), response, failing);

        assertThat(response.getStatus()).isEqualTo(500);
        // One line in any console format: the tests of this JVM may have left text or ECS behind.
        assertThat(output.getAll().lines().filter(line -> line.contains("ERROR") && line.contains("unexpected_failure")))
                .hasSize(1);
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

    @Test
    void theStructuredStackTraceNamesTheSqlStateAndTheFileAndNoMessage() throws Exception {
        var text = new StringBuilder();

        new MessageFreeStackTraces().printStackTrace(new IllegalStateException("synthetic-outer-value",
                new SQLException("synthetic-row-value", "28P01", new NoSuchFileException(
                        "/synthetic/absent.crt", null, "synthetic-reason-value"))), text);

        assertThat(text).contains("java.sql.SQLException [SQLSTATE 28P01]",
                "java.nio.file.NoSuchFileException [/synthetic/absent.crt]")
                .doesNotContain("synthetic-outer-value", "synthetic-row-value", "synthetic-reason-value");
    }

    @Test
    void theMessageOfTheFileNotFoundExceptionOfTheJdkNamesTheFileAndThatOfASubclassIsNotRepeated() throws Exception {
        var text = new StringBuilder();

        new MessageFreeStackTraces().printStackTrace(new FileNotFoundException("/synthetic/absent.crt (absent)"),
                text);
        new MessageFreeStackTraces().printStackTrace(new FileNotFoundException("synthetic-subclass-value") {
        }, text);
        new MessageFreeStackTraces().printStackTrace(
                new FileNotFoundException("https://example.test/synthetic-url-value"), text);

        assertThat(text).contains("java.io.FileNotFoundException [/synthetic/absent.crt (absent)]")
                .doesNotContain("synthetic-subclass-value", "synthetic-url-value");
    }

    @Test
    void aStateOutsideTheSqlStateFormatIsNotRepeated() throws Exception {
        for (var state : new String[] {"synthetic-state", "28p01", "28P011", null}) {
            var text = new StringBuilder();

            new MessageFreeStackTraces().printStackTrace(new SQLException("synthetic-row-value", state), text);

            assertThat(text).contains("java.sql.SQLException").doesNotContain("SQLSTATE", "synthetic-row-value");
        }
    }
}
