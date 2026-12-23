package com.hotelmanagement.invitation;

import com.hotelmanagement.organization.OrganizationRole;
import com.hotelmanagement.user.User;
import java.time.Instant;
import java.util.UUID;

/**
 * An invitation as an organization's owners and admins see it. Built inside a transaction (it reads lazy
 * relations). {@code status} is the EFFECTIVE status at the time of the call: an invitation stored as PENDING
 * whose expiry has been reached is shown as EXPIRED. It never carries a token (invitations have none).
 */
public record InvitationView(
        UUID id,
        UUID organizationId,
        String organizationName,
        UUID invitedUserId,
        String invitedEmail,
        OrganizationRole role,
        InvitationStatus status,
        Person invitedBy,
        Instant createdAt,
        Instant lastSentAt,
        int sendCount,
        Instant expiresAt,
        Instant closedAt,
        Person cancelledBy,
        boolean cancelledBySystem) {

    /** Who, by id and display name. */
    public record Person(UUID id, String name) {
        static Person of(User user) {
            return user == null ? null : new Person(user.getId(), user.getName());
        }
    }

    static InvitationView from(OrganizationInvitation invitation, Instant now) {
        return new InvitationView(
                invitation.getId(),
                invitation.getOrganization().getId(),
                invitation.getOrganization().getName(),
                invitation.getInvitedUser().getId(),
                invitation.getInvitedEmail(),
                invitation.getRole(),
                invitation.effectiveStatus(now),
                Person.of(invitation.getInvitedBy()),
                invitation.getCreatedAt(),
                invitation.getLastSentAt(),
                invitation.getSendCount(),
                invitation.getExpiresAt(),
                invitation.getClosedAt(),
                Person.of(invitation.getCancelledBy()),
                invitation.isCancelledBySystem());
    }
}
