package com.hotelmanagement.invitation;

/**
 * The invited user's membership in the organization is SUSPENDED. A suspended membership is frozen at
 * organization level, so accepting an invitation must not change it. The invitation itself is left untouched.
 */
public class MembershipSuspendedException extends IllegalStateException {
    public MembershipSuspendedException(String message) {
        super(message);
    }
}
