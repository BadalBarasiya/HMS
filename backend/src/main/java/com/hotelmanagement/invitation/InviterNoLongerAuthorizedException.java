package com.hotelmanagement.invitation;

/**
 * When an invitation is accepted, the person who sent it must still be allowed to invite for that role.
 * This is thrown when they are not (removed, deactivated, demoted, or unverified).
 */
public class InviterNoLongerAuthorizedException extends IllegalStateException {
    public InviterNoLongerAuthorizedException(String message) {
        super(message);
    }
}
