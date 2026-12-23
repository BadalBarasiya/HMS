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
        var view = OrganizationMembershipView.from(membership, true);

        assertNotNull(view.id());
        assertEquals(user.getId(), view.userId());
        assertEquals(organization.getId(), view.organizationId());
        assertEquals("Test User", view.name());
        assertEquals("test@example.com", view.email());
        assertEquals(OrganizationRole.ORGANIZATION_MEMBER, view.role());
        assertEquals(MembershipStatus.INACTIVE, view.status());
        assertNotNull(view.createdAt());
        assertEquals(view.createdAt(), view.updatedAt());
    }

    @Test
    void theViewHasExactlyTheAgreedFieldsInOrderAndNothingSensitive() {
        var names = java.util.Arrays.stream(OrganizationMembershipView.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName).toList();

        assertEquals(java.util.List.of("id", "userId", "organizationId", "name", "email", "role", "status",
                "createdAt", "updatedAt"), names);
        for (String name : names) {
            String lower = name.toLowerCase();
            assertFalse(lower.contains("password") || lower.contains("hash") || lower.contains("token")
                    || lower.contains("verified") || lower.contains("secret"), name);
        }
    }

    @Test
    void theEmailIsLeftOutWhenTheViewerMayNotSeeIt() {
        var membership = new OrganizationMembership(user, organization,
                OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);

        var hidden = OrganizationMembershipView.from(membership, false);

        assertNull(hidden.email());
        assertEquals("Test User", hidden.name());
        assertEquals(OrganizationRole.ORGANIZATION_ADMIN, hidden.role());
    }

    @Test
    void onlyOwnersAndAdminsMayViewEmails() {
        assertTrue(OrganizationMembershipView.mayViewEmails(OrganizationRole.ORGANIZATION_OWNER));
        assertTrue(OrganizationMembershipView.mayViewEmails(OrganizationRole.ORGANIZATION_ADMIN));
        assertFalse(OrganizationMembershipView.mayViewEmails(OrganizationRole.ORGANIZATION_MEMBER));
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
