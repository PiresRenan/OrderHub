package io.github.piresrenan.orderhub.storefront.adapter.in.web;

import java.net.URI;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import io.github.piresrenan.orderhub.storefront.application.port.in.StorefrontAccessDeniedException;

/** The failures only the storefront has; the rest of the boundary is answered by the shared handlers. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = StorefrontController.class)
public final class StorefrontExceptionHandler {

    @ExceptionHandler(StorefrontAccessDeniedException.class)
    ResponseEntity<ProblemDetail> denied() {
        return problem(HttpStatus.FORBIDDEN,
                "customer-catalog-access-denied", "Customer catalog access denied",
                "The requested customer catalog operation is not permitted.", "CUSTOMER_CATALOG_ACCESS_DENIED");
    }

    @ExceptionHandler(StorefrontRequestInvalidException.class)
    ResponseEntity<ProblemDetail> invalid() {
        return problem(HttpStatus.BAD_REQUEST,
                "validation", "Request validation failed",
                "One or more request fields are invalid.", "REQUEST_VALIDATION_FAILED");
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String type, String title, String detail,
            String code) {
        var problem = ProblemDetail.forStatus(status);
        problem.setType(URI.create("urn:orderhub:problem:" + type));
        problem.setTitle(title);
        problem.setDetail(detail);
        problem.setProperty("code", code);
        return ResponseEntity.status(status).body(problem);
    }
}
