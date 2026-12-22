package com.hotelmanagement.common;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every exception thrown while handling a request into an {@link ApiError}.
 *
 * Because the response is written here, the servlet container never performs an
 * internal /error dispatch, so a real 404/400/409 is no longer rewritten to 401.
 * Extending {@link ResponseEntityExceptionHandler} keeps Spring's own web errors
 * (405, 415, missing parameters, unknown paths) at their proper status instead of
 * letting the catch-all below turn them into 500.
 *
 * Lowest precedence: more specific advice (for example AuthExceptionHandler) is asked first.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(AccessDeniedException exception) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiError.of(HttpStatus.FORBIDDEN, "Access denied"));
    }

    /** Anything not handled elsewhere: log the details on the server, send a generic message. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception exception, HttpServletRequest request) {
        log.error("Unhandled exception for {} {}", request.getMethod(), request.getRequestURI(), exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiError.of(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error"));
    }

    /** Every exception Spring's base class handles ends up here; the body is always an ApiError. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        return new ResponseEntity<>(
                new ApiError(statusCode.value(), messageFor(exception, statusCode), null),
                headers, statusCode);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        List<String> errors = new ArrayList<>();
        exception.getBindingResult().getFieldErrors()
                .forEach(error -> errors.add(error.getField() + ": " + error.getDefaultMessage()));
        exception.getBindingResult().getGlobalErrors()
                .forEach(error -> errors.add(String.valueOf(error.getDefaultMessage())));
        errors.sort(String::compareTo);

        String message = errors.isEmpty() ? "Validation failed" : String.join("; ", errors);
        return new ResponseEntity<>(
                new ApiError(status.value(), message, errors.isEmpty() ? null : errors),
                headers, status);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return new ResponseEntity<>(
                new ApiError(status.value(), "Malformed request body", null), headers, status);
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(
            TypeMismatchException exception, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        String name = exception instanceof MethodArgumentTypeMismatchException mismatch
                ? mismatch.getName()
                : exception.getPropertyName();
        // The rejected value is deliberately not echoed back.
        String message = name == null ? "Invalid request value" : "Invalid value for '" + name + "'";
        return new ResponseEntity<>(new ApiError(status.value(), message, null), headers, status);
    }

    private static String messageFor(Exception exception, HttpStatusCode statusCode) {
        if (statusCode.is5xxServerError()) {
            return statusCode.value() == 500
                    ? "Internal server error"
                    : reasonPhrase(statusCode);
        }
        // Reasons on ResponseStatusException are written by this code base, so they are safe to return.
        if (exception instanceof ResponseStatusException responseStatus
                && responseStatus.getReason() != null
                && !responseStatus.getReason().isBlank()) {
            return responseStatus.getReason();
        }
        return reasonPhrase(statusCode);
    }

    private static String reasonPhrase(HttpStatusCode statusCode) {
        HttpStatus status = HttpStatus.resolve(statusCode.value());
        return status != null ? status.getReasonPhrase() : "Error";
    }
}
