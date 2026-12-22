package com.hotelmanagement.auth.verification;

import java.time.Duration;

/** Too many verification emails requested. {@code retryAfter} says how long to wait (shown as Retry-After). */
public class RateLimitExceededException extends RuntimeException {

    private final Duration retryAfter;

    public RateLimitExceededException(String message, Duration retryAfter) {
        super(message);
        this.retryAfter = retryAfter;
    }

    public Duration getRetryAfter() {
        return retryAfter;
    }
}
