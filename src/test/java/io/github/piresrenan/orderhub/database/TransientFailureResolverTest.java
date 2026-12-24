package io.github.piresrenan.orderhub.database;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;

/**
 * Why: a client may repeat a request only when the failure left nothing written, or when the route is idempotent.
 * Covers: each SQLSTATE and exception kind of the classification, the response, the repeatable-route rule and the
 * rule that an answered failure is never read from the inside.
 * Prevents: a retryable response for a write that may have happened on a route that cannot be repeated, and a
 * {@code 409} answer turned into {@code 503} because its cause is a lock timeout (#72).
 */
class TransientFailureResolverTest {

    private final TransientFailureResolver resolver = new TransientFailureResolver(
            request -> "POST".equals(request.getMethod()) && "/orders".equals(request.getRequestURI()));

    private static final class Answered extends RuntimeException implements AnsweredFailure {
        private static final long serialVersionUID = 1L;

        Answered(Throwable cause) {
            super("answered", cause);
        }
    }

    @Test
    void everyNotWrittenCauseIsRetryableOnAnyRoute() throws Exception {
        var causes = new Exception[] {
                new SQLException("x", "40001"), new SQLException("x", "40P01"), new SQLException("x", "55P03"),
                new SQLException("x", "57014"), new SQLException("x", "53300"),
                new SQLTransientConnectionException("pool"),
                new TransactionTimedOutException("late"),
                new CannotCreateTransactionException("begin"),
                new CannotGetJdbcConnectionException("pool", new SQLException("x")) };
        for (var cause : causes) {
            var response = answer("GET", "/catalog/products", new RuntimeException("wrapped", cause));
            assertThat(response).as(cause.toString()).isNotNull();
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(response.getHeader("Retry-After")).isEqualTo("1");
            assertThat(response.getContentType()).startsWith("application/problem+json");
            assertThat(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                    .contains("\"type\":\"urn:orderhub:problem:temporarily-unavailable\"")
                    .contains("\"code\":\"TEMPORARILY_UNAVAILABLE\"");
        }
    }

    @Test
    void aLostConnectionIsRetryableOnlyWhereTheRequestCanBeRepeated() {
        for (var state : new String[] {"08006", "08003", "57P01", "57P02", "57P03"}) {
            var failure = new DataAccessResourceFailureException("lost", new SQLException("x", state));

            assertThat(answer("POST", "/orders", failure)).as(state).isNotNull();
            assertThat(answer("PUT", "/inventory/policy", failure)).as(state).isNull();
            assertThat(answer("GET", "/orders", failure)).as(state).isNull();
        }
    }

    @Test
    void otherFailuresAreLeftToTheOtherResolvers() {
        assertThat(answer("POST", "/orders", new IllegalStateException("x"))).isNull();
        assertThat(answer("POST", "/orders", new RuntimeException(new SQLException("x", "23505")))).isNull();
    }

    @Test
    void aFailureThatHasItsOwnAnswerIsNotReadFromTheInside() {
        var inProgress = new Answered(new SQLException("x", "55P03"));

        assertThat(answer("POST", "/orders", inProgress)).isNull();
        assertThat(TransientFailures.classify(inProgress).outcome()).isEqualTo(TransientFailures.Outcome.OTHER);
    }

    @Test
    void theMetricReasonKeepsItsPrecedence() {
        assertThat(TransientFailures.classify(new RuntimeException(new SQLException("x", "55P03"))).reason())
                .isEqualTo(TransientFailures.Reason.LOCK_TIMEOUT);
        assertThat(TransientFailures.classify(new RuntimeException(new SQLException("x", "40P01"))).reason())
                .isEqualTo(TransientFailures.Reason.DEADLOCK);
        assertThat(TransientFailures.classify(new RuntimeException(new SQLException("x", "08006"))).reason())
                .isEqualTo(TransientFailures.Reason.TRANSIENT_DATABASE);
        assertThat(TransientFailures.classify(new RuntimeException("x")).reason())
                .isEqualTo(TransientFailures.Reason.NONE);
    }

    private MockHttpServletResponse answer(String method, String path, Exception exception) {
        var response = new MockHttpServletResponse();
        var view = resolver.resolveException(new MockHttpServletRequest(method, path), response, null, exception);
        return view == null ? null : response;
    }
}
