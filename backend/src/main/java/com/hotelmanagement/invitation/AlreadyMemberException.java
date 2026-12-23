package com.hotelmanagement.invitation;

/** The user already has an ACTIVE membership in this organization, so there is nothing to invite them to. */
public class AlreadyMemberException extends IllegalStateException {
    public AlreadyMemberException(String message) {
        super(message);
    }
}
