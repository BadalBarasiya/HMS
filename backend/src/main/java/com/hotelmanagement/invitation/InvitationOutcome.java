package com.hotelmanagement.invitation;

/**
 * The result of creating or resending an invitation. The invitation is saved whether or not the notification
 * email could be delivered; {@code notificationSent} says whether the mail server took the message.
 */
public record InvitationOutcome(InvitationView invitation, boolean notificationSent) {}
