package io.reconguard.reconciliation.management.api;

import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.EmbeddingUnavailableException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * D3: every management endpoint answers errors as RFC 7807 {@code application/problem+json}. Extends Spring's
 * handler so framework errors (validation, bad params, wrong method, unknown path, ...) are problem details too. It is
 * not package-scoped on purpose: a 405/404 has no handler method, so a scoped advice would never see it.
 */
@RestControllerAdvice
public class ManagementProblemAdvice extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ManagementProblemAdvice.class);

    @ExceptionHandler(NotFoundException.class)
    ProblemDetail notFound(NotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Not found", e.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    ProblemDetail conflict(ConflictException e) {
        return problem(HttpStatus.CONFLICT, "Conflict", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
    }

    @ExceptionHandler(EmbeddingUnavailableException.class)
    ProblemDetail embeddingUnavailable(EmbeddingUnavailableException e) {
        log.warn("Embedding backend problem: {}", e.getMessage());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Embedding service unavailable", e.getMessage());
    }

    /** Method security ({@code @PreAuthorize}) and a missing tenant claim surface here. */
    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail accessDenied(AccessDeniedException e) {
        return problem(HttpStatus.FORBIDDEN, "Access denied", "The token is not allowed to access this resource.");
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        log.error("Unhandled management API error", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error", "Unexpected error.");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        return pd;
    }
}
