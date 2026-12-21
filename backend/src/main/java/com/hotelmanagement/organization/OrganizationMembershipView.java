package com.hotelmanagement.organization;

import java.time.Instant;
import java.util.UUID;

public record OrganizationMembershipView(
        UUID id, UUID userId, UUID organizationId, OrganizationRole role,
        MembershipStatus status, Instant createdAt, Instant updatedAt) {

    public static OrganizationMembershipView from(OrganizationMembership membership) {
        return new OrganizationMembershipView(
                membership.getId(), membership.getUser().getId(), membership.getOrganization().getId(),
                membership.getRole(), membership.getStatus(), membership.getCreatedAt(), membership.getUpdatedAt());
    }
}
