package com.hotelmanagement.invitation;

/** The invitation was already accepted, declined, cancelled or marked expired. */
public class InvitationNotPendingException extends IllegalStateException {
    public InvitationNotPendingException(String message) {
        super(message);
    }
}
