package io.github.piresrenan.orderhub.telemetry;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.Ordered;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/** Keeps the exception of a request for the log line of its answer. It resolves nothing. */
final class FailureCapture implements HandlerExceptionResolver, Ordered {

    static final String ATTRIBUTE = FailureCapture.class.getName() + ".failure";

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
            Exception exception) {
        request.setAttribute(ATTRIBUTE, exception);
        return null;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
