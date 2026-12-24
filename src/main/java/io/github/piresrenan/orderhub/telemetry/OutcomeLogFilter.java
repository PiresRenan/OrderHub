package io.github.piresrenan.orderhub.telemetry;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Logs the refusals and the unexpected failures of every route, once each. A failure that nothing else answered gets
 * the uniform {@code 500} here and does not reach the server, so the server does not log it again.
 */
final class OutcomeLogFilter extends OncePerRequestFilter {

    static final String BODY = "{\"type\":\"urn:orderhub:problem:internal-error\","
            + "\"title\":\"Internal server error\",\"status\":500,"
            + "\"detail\":\"The request could not be completed.\","
            + "\"code\":\"INTERNAL_ERROR\"}";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException failure) {
            OperationalEvent.UNEXPECTED_FAILURE.record(failure);
            if (!response.isCommitted()) {
                response.reset();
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
            OperationalEvent.UNEXPECTED_FAILURE.record((Throwable) request.getAttribute(FailureCapture.ATTRIBUTE));
        }
    }
}
