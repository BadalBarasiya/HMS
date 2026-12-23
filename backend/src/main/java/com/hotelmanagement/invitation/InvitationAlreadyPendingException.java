package com.hotelmanagement.invitation;

/** The user already has a live pending invitation to this organization. */
public class InvitationAlreadyPendingException extends IllegalStateException {
    public InvitationAlreadyPendingException(String message) {
        super(message);
    }
}
