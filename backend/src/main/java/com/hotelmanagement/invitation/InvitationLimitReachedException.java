package com.hotelmanagement.invitation;

/** The organization already has the maximum number of live (pending, unexpired) invitations. */
public class InvitationLimitReachedException extends IllegalStateException {
    public InvitationLimitReachedException(String message) {
        super(message);
    }
}
