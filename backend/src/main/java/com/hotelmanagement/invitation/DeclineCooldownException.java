package com.hotelmanagement.invitation;

import java.time.Duration;

/** The invited user declined an invitation to this organization too recently to be invited again. */
public class DeclineCooldownException extends InvitationRateLimitedException {
    public DeclineCooldownException(String message, Duration retryAfter) {
        super(message, retryAfter);
    }
}
