package com.hotelmanagement.invitation;

import com.hotelmanagement.organization.OrganizationRole;
import java.time.Instant;
import java.util.UUID;

/**
 * An invitation as the invited user sees it: only what they need to decide. No email address, send count or
 * other internal detail, and only invitations that can still be accepted.
 */
public record ReceivedInvitationView(
        UUID id,
        UUID organizationId,
        String organizationName,
        OrganizationRole role,
        String invitedByName,
        Instant createdAt,
        Instant expiresAt) {

    static ReceivedInvitationView from(OrganizationInvitation invitation) {
        return new ReceivedInvitationView(
                invitation.getId(),
                invitation.getOrganization().getId(),
                invitation.getOrganization().getName(),
                invitation.getRole(),
                invitation.getInvitedBy().getName(),
                invitation.getCreatedAt(),
                invitation.getExpiresAt());
    }
}
