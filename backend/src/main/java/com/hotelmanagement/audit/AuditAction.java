package com.hotelmanagement.audit;

/** What happened. New actions can be added without a database migration. */
public enum AuditAction {
    VERIFICATION_EMAIL_SENT,
    EMAIL_VERIFIED,
    INVITATION_CREATED,
    INVITATION_RESENT,
    INVITATION_CANCELLED,
    INVITATION_ACCEPTED,
    INVITATION_DECLINED,
    INVITATION_EXPIRED,
    MEMBERSHIP_CREATED,
    MEMBERSHIP_REACTIVATED
}
