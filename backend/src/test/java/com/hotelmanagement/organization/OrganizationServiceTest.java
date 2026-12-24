package com.hotelmanagement.organization;

import com.hotelmanagement.user.User;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Organization service tests. The real OrganizationAccessService runs over a mocked membership repository, so the
 * role and tenant rules are exercised, not stubbed away. The hotel operations moved to HotelService and are tested
 * in HotelServiceTest with the same role and tenant cases.
 */
class OrganizationServiceTest {
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final OrganizationMembershipRepository memberships = mock(OrganizationMembershipRepository.class);
    private final OrganizationService service =
        new OrganizationService(organizations, new OrganizationAccessService(memberships));

    /** Creates a user with the given membership in the organization and returns the user's id. */
    private UUID actorWith(Organization organization, OrganizationRole role, MembershipStatus status) {
        User user = new User("Actor", "actor-" + UUID.randomUUID() + "@example.com", "hash");
        OrganizationMembership membership = new OrganizationMembership(user, organization, role, status);
        when(memberships.findByUserIdAndOrganizationId(user.getId(), organization.getId()))
            .thenReturn(Optional.of(membership));
        return user.getId();
    }

    private UUID owner(Organization organization) {
        return actorWith(organization, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
    }

    private static void assertStatus(HttpStatus expected, Executable action) {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class, action);
        assertEquals(expected.value(), exception.getStatusCode().value());
    }

    @Test
    void renamesOrganization() {
        Organization organization = new Organization("Acme");
        UUID actor = owner(organization);
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        assertEquals("Harbor Group",
            service.renameOrganization(actor, organization.getId(), "  Harbor Group  ").name());
    }

    // ----- listing is scoped to the user's own organizations -------------------------------------------

    @Test
    void listReturnsOnlyOrganizationsWhereTheUserIsAnActiveMember() {
        Organization mine = new Organization("Mine");
        UUID actor = UUID.randomUUID();
        when(organizations.findByMemberUserIdAndStatus(actor, MembershipStatus.ACTIVE)).thenReturn(List.of(mine));

        List<OrganizationView> result = service.list(actor);

        assertEquals(1, result.size());
        assertEquals(mine.getId(), result.getFirst().id());
        verify(organizations, never()).findAll();
    }

    @Test
    void userWithNoActiveMembershipsSeesNoOrganizations() {
        UUID actor = UUID.randomUUID();
        when(organizations.findByMemberUserIdAndStatus(actor, MembershipStatus.ACTIVE)).thenReturn(List.of());
        assertTrue(service.list(actor).isEmpty());
    }

    // ----- only an owner renames the organization -------------------------------------------------------------

    @Test
    void organizationMemberCannotRenameTheOrganization() {
        Organization organization = new Organization("Acme");
        UUID member = actorWith(organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        assertStatus(HttpStatus.FORBIDDEN, () -> service.renameOrganization(member, organization.getId(), "Hijacked"));
        assertEquals("Acme", organization.getName());
    }

    @Test
    void adminCannotRenameTheOrganization() {
        Organization organization = new Organization("Acme");
        UUID admin = actorWith(organization, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        assertStatus(HttpStatus.FORBIDDEN, () -> service.renameOrganization(admin, organization.getId(), "Hijacked"));
        assertEquals("Acme", organization.getName());
    }

    // ----- inactive memberships have no access at all ---------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"INACTIVE", "INVITED", "SUSPENDED"})
    void nonActiveMembershipsGetNotFound(MembershipStatus status) {
        Organization organization = new Organization("Acme");
        UUID actor = actorWith(organization, OrganizationRole.ORGANIZATION_OWNER, status);

        assertStatus(HttpStatus.NOT_FOUND, () -> service.renameOrganization(actor, organization.getId(), "Hijacked"));
        assertEquals("Acme", organization.getName());
    }

    // ----- tenant isolation -----------------------------------------------------------------------------------

    @Test
    void ownerOfAnotherOrganizationGetsNotFound() {
        Organization mine = new Organization("Mine");
        Organization theirs = new Organization("Theirs");
        UUID actor = owner(mine);

        assertStatus(HttpStatus.NOT_FOUND, () -> service.renameOrganization(actor, theirs.getId(), "Hijacked"));
        assertEquals("Theirs", theirs.getName());
    }
}
