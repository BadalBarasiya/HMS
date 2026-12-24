package com.hotelmanagement.hotel;

import com.hotelmanagement.common.ApiError;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns the hotel, room type and room conflicts into the standard {@link ApiError} with a stable {@code code}.
 * Each handler names one exact exception class, so an unexpected error still reaches the catch-all in
 * ApiExceptionHandler and is reported as a plain 500. Messages are fixed text; nothing from the exception leaks.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class HotelExceptionHandler {

    @ExceptionHandler(HotelConflictException.class)
    public ResponseEntity<ApiError> handleConflict(HotelConflictException exception) {
        return conflict(exception.getMessage(), exception.getCode());
    }

    @ExceptionHandler(InvalidRoomStatusTransitionException.class)
    public ResponseEntity<ApiError> handleInvalidTransition(InvalidRoomStatusTransitionException exception) {
        return conflict("This room status change is not allowed", "INVALID_ROOM_STATUS_TRANSITION");
    }

    /** Two people changed the same room at once: the second change is refused instead of overwriting the first. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ApiError> handleConcurrentChange(OptimisticLockingFailureException exception) {
        return conflict("This record was changed by someone else. Reload it and try again.", "CONCURRENT_MODIFICATION");
    }

    /** The hotel row stayed locked by another request for longer than the lock timeout: nothing changed, retry. */
    @ExceptionHandler(HotelBusyException.class)
    public ResponseEntity<ApiError> handleBusy(HotelBusyException exception) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header("Retry-After", "1")
                .body(ApiError.of(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage(), HotelBusyException.CODE));
    }

    private static ResponseEntity<ApiError> conflict(String message, String code) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiError.of(HttpStatus.CONFLICT, message, code));
    }
}
