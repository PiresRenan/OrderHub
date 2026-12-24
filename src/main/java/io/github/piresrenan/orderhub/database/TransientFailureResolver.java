package io.github.piresrenan.orderhub.database;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.function.Predicate;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.Ordered;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

import io.github.piresrenan.orderhub.telemetry.OperationalEvent;

/**
 * Answers a transient database failure with {@code 503}, {@code Retry-After: 1} and a stable problem code.
 *
 * <p>It runs before every other resolver. A failure that left nothing written is answered on every route; a failure
 * that may have been written only on the routes the caller can repeat safely. Anything else is left to the other
 * resolvers (it returns {@code null}).</p>
 */
final class TransientFailureResolver implements HandlerExceptionResolver, Ordered {

    static final String BODY = "{\"type\":\"urn:orderhub:problem:temporarily-unavailable\","
            + "\"title\":\"Service Unavailable\",\"status\":503,"
            + "\"detail\":\"The service is temporarily unavailable. The request can be repeated.\","
            + "\"code\":\"TEMPORARILY_UNAVAILABLE\"}";

    private final Predicate<HttpServletRequest> repeatable;

    TransientFailureResolver(Predicate<HttpServletRequest> repeatable) {
        this.repeatable = repeatable;
    }

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
            Exception exception) {
        var outcome = TransientFailures.classify(exception).outcome();
        if (outcome == TransientFailures.Outcome.OTHER
                || outcome == TransientFailures.Outcome.UNKNOWN && !repeatable.test(request)) {
            return null;
        }
        OperationalEvent.TRANSIENT_FAILURE.record(exception);
        response.setStatus(503);
        response.setContentType("application/problem+json");
        response.setHeader("Retry-After", "1");
        response.setHeader("Cache-Control", "no-store");
        try {
            response.getWriter().write(BODY);
        } catch (IOException ioException) {
            throw new UncheckedIOException(ioException);
        }
        return new ModelAndView();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
