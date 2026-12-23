package com.hotelmanagement.organization;

import java.time.Instant;
import java.util.UUID;

/**
 * A membership as the API returns it. {@code name} and {@code email} are the member's display name and address,
 * read from the user the membership already points to. Nothing else from the user (no password hash, no
 * verification state, no tokens) is ever copied here.
 *
 * <p>Email privacy: {@code email} is {@code null} unless the viewer may see it. There is deliberately no
 * factory without the {@code includeEmail} decision, so no endpoint can expose emails by accident; the service
 * decides from the viewer's own ACTIVE membership (see {@link #mayViewEmails}).
 */
public record OrganizationMembershipView(
        UUID id, UUID userId, UUID organizationId, String name, String email, OrganizationRole role,
        MembershipStatus status, Instant createdAt, Instant updatedAt) {

    /** Owners and admins may see every member's email; plain members may not. */
    public static boolean mayViewEmails(OrganizationRole viewerRole) {
        return viewerRole == OrganizationRole.ORGANIZATION_OWNER || viewerRole == OrganizationRole.ORGANIZATION_ADMIN;
    }

    public static OrganizationMembershipView from(OrganizationMembership membership, boolean includeEmail) {
        return new OrganizationMembershipView(
                membership.getId(), membership.getUser().getId(), membership.getOrganization().getId(),
                membership.getUser().getName(), includeEmail ? membership.getUser().getEmail() : null,
                membership.getRole(), membership.getStatus(), membership.getCreatedAt(), membership.getUpdatedAt());
    }
}
