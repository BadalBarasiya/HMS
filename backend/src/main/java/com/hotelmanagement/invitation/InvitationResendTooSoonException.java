package com.hotelmanagement.invitation;

/** The invitation was sent or resent too recently to be sent again. */
public class InvitationResendTooSoonException extends IllegalStateException {
    public InvitationResendTooSoonException(String message) {
        super(message);
    }
}
