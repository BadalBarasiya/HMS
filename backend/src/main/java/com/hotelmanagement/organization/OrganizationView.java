package com.hotelmanagement.organization;

import java.time.Instant;
import java.util.UUID;

public record OrganizationView(UUID id, String name, Instant createdAt, Instant updatedAt) {
    public static OrganizationView from(Organization organization) {
        return new OrganizationView(organization.getId(), organization.getName(), organization.getCreatedAt(), organization.getUpdatedAt());
    }
}
