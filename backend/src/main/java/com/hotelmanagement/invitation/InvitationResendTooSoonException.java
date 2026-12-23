package com.hotelmanagement.invitation;

import java.time.Duration;

/** The invitation was sent or resent too recently to be sent again. */
public class InvitationResendTooSoonException extends InvitationRateLimitedException {
    public InvitationResendTooSoonException(String message, Duration retryAfter) {
        super(message, retryAfter);
    }
}
