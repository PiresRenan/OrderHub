package io.github.piresrenan.orderhub.telemetry;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.DisconnectedClientHelper;

/**
 * Logs the refusals and the unexpected failures of every route, once each. A failure that nothing else answered gets
 * the uniform {@code 500} here and does not reach the server, so the server does not log it again. A client that
 * leaves in the middle of an answer is not a failure: it is neither logged nor answered.
 */
final class OutcomeLogFilter extends OncePerRequestFilter {

    static final String BODY = "{\"type\":\"urn:orderhub:problem:internal-error\","
            + "\"title\":\"Internal server error\",\"status\":500,"
            + "\"detail\":\"The request could not be completed.\","
            + "\"code\":\"INTERNAL_ERROR\"}";

    /** Headers of the security chain that the uniform answer keeps. */
    private static final List<String> SECURITY_HEADERS = List.of("X-Content-Type-Options", "X-Frame-Options",
            "X-XSS-Protection", "Strict-Transport-Security");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException failure) {
            if (DisconnectedClientHelper.isClientDisconnectedException(failure)) {
                return;
            }
            OperationalEvent.UNEXPECTED_FAILURE.record(failure);
            if (!response.isCommitted()) {
                reset(response);
                response.setStatus(500);
                response.setContentType("application/problem+json");
                response.setHeader("Cache-Control", "no-store");
                response.getWriter().write(BODY);
            }
            return;
        }
        if (response.getStatus() == 403) {
            OperationalEvent.ACCESS_DENIED.record();
        } else if (response.getStatus() == 500) {
            var failure = (Throwable) request.getAttribute(FailureCapture.ATTRIBUTE);
            if (failure == null || !DisconnectedClientHelper.isClientDisconnectedException(failure)) {
                OperationalEvent.UNEXPECTED_FAILURE.record(failure);
            }
        }
    }

    /**
     * Discards what was half written. A full reset is needed, so that the writer can be used after the output stream;
     * it also drops the headers, so those of the security chain are put back.
     */
    private static void reset(HttpServletResponse response) {
        var kept = new LinkedHashMap<String, Collection<String>>();
        for (var name : SECURITY_HEADERS) {
            kept.put(name, List.copyOf(response.getHeaders(name)));
        }
        response.reset();
        kept.forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
    }
}
