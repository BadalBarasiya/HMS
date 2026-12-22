package com.hotelmanagement.invitation;

/** The invitation's expiry time has been reached, so it can no longer be accepted or declined. */
public class InvitationExpiredException extends IllegalStateException {
    public InvitationExpiredException(String message) {
        super(message);
    }
}
