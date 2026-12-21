package com.hotelmanagement.organization;

import com.hotelmanagement.user.User;
import jakarta.validation.Validation;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OrganizationMembershipTest {
    private final User user = new User("Test User", "test@example.com", "test-placeholder");
    private final Organization organization = new Organization("Test Organization");

    @Test
    void initializesAndMapsMembershipData() {
        var membership = new OrganizationMembership(user, organization,
                OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE);
        var view = OrganizationMembershipView.from(membership);

        assertNotNull(view.id());
        assertEquals(user.getId(), view.userId());
        assertEquals(organization.getId(), view.organizationId());
        assertEquals(OrganizationRole.ORGANIZATION_MEMBER, view.role());
        assertEquals(MembershipStatus.INACTIVE, view.status());
        assertNotNull(view.createdAt());
        assertEquals(view.createdAt(), view.updatedAt());
    }

    @Test
    void rejectsMissingRequiredFields() {
        var role = OrganizationRole.ORGANIZATION_MEMBER;
        var status = MembershipStatus.ACTIVE;
        assertThrows(NullPointerException.class, () -> new OrganizationMembership(null, organization, role, status));
        assertThrows(NullPointerException.class, () -> new OrganizationMembership(user, null, role, status));
        assertThrows(NullPointerException.class, () -> new OrganizationMembership(user, organization, null, status));
        assertThrows(NullPointerException.class, () -> new OrganizationMembership(user, organization, role, null));
    }

    @Test
    void validatesRequiredPersistenceFields() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var membership = new OrganizationMembership(user, organization,
                    OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
            assertTrue(validator.validate(membership).isEmpty());
            Set<String> missing = validator.validate(new OrganizationMembership()).stream()
                    .map(violation -> violation.getPropertyPath().toString())
                    .collect(Collectors.toSet());
            assertEquals(Set.of("user", "organization", "role", "status", "createdAt", "updatedAt"), missing);
        }
    }
}
