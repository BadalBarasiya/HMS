package com.hotelmanagement.invitation;

import com.hotelmanagement.organization.OrganizationMembership;
import com.hotelmanagement.organization.OrganizationRole;
import java.time.Instant;
import java.util.UUID;

/**
 * What the invited user gets back after accepting or declining. Only ids, the organization name, the role and
 * the outcome: no email address, no inviter details and no internal counters. Built inside the transaction
 * (it reads the invitation's lazy organization).
 *
 * <p>After a decline, {@code membershipId} and {@code membershipStatus} are null and {@code reactivated} is false.
 */
public record InvitationDecisionView(
        UUID invitationId,
        InvitationStatus status,
        UUID organizationId,
        String organizationName,
        OrganizationRole role,
        UUID membershipId,
        String membershipStatus,
        boolean reactivated,
        Instant closedAt) {

    static InvitationDecisionView accepted(
            OrganizationInvitation invitation, OrganizationMembership membership, boolean reactivated) {
        return new InvitationDecisionView(
                invitation.getId(),
                invitation.getStatus(),
                invitation.getOrganization().getId(),
                invitation.getOrganization().getName(),
                invitation.getRole(),
                membership.getId(),
                membership.getStatus().name(),
                reactivated,
                invitation.getClosedAt());
    }

    static InvitationDecisionView declined(OrganizationInvitation invitation) {
        return new InvitationDecisionView(
                invitation.getId(),
                invitation.getStatus(),
                invitation.getOrganization().getId(),
                invitation.getOrganization().getName(),
                invitation.getRole(),
                null,
                null,
                false,
                invitation.getClosedAt());
    }
}
