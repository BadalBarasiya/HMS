package com.hotelmanagement.invitation;

import java.time.Duration;
import java.util.Objects;

/**
 * Base for the invitation refusals that say "try again after a while": a resend that is too soon and a new
 * invitation to someone who declined recently. {@code retryAfter} is always positive and is returned to the
 * client as the Retry-After header.
 */
public abstract class InvitationRateLimitedException extends IllegalStateException {

    private final Duration retryAfter;

    protected InvitationRateLimitedException(String message, Duration retryAfter) {
        super(message);
        Objects.requireNonNull(retryAfter, "retryAfter");
        if (retryAfter.isZero() || retryAfter.isNegative()) {
            throw new IllegalArgumentException("retryAfter must be positive");
        }
        this.retryAfter = retryAfter;
    }

    /** How long the caller must wait before the same request can succeed. */
    public Duration getRetryAfter() {
        return retryAfter;
    }
}
