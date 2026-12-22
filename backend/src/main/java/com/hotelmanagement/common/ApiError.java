package com.hotelmanagement.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.springframework.http.HttpStatus;

/**
 * The single JSON shape the API uses for error responses.
 * It never carries stack traces, exception class names or rejected input values.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(int status, String message, List<String> errors, String code) {

    public ApiError(int status, String message, List<String> errors) {
        this(status, message, errors, null);
    }

    public static ApiError of(HttpStatus status, String message) {
        return new ApiError(status.value(), message, null, null);
    }

    /** {@code code} is a stable machine-readable value the frontend can switch on, for example RATE_LIMITED. */
    public static ApiError of(HttpStatus status, String message, String code) {
        return new ApiError(status.value(), message, null, code);
    }
}
