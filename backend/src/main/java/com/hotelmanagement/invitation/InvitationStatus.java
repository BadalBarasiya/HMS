package com.hotelmanagement.invitation;

/**
 * Stored invitation status. EXPIRED is only a lazily written marker: whether an invitation is expired
 * is decided by its expiry timestamp, never by this value (see OrganizationInvitation#effectiveStatus).
 */
public enum InvitationStatus {
    PENDING,
    ACCEPTED,
    DECLINED,
    CANCELLED,
    EXPIRED
}
