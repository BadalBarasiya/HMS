package com.hotelmanagement.organization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hotelmanagement.user.User;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class OrganizationAccessServiceTest {

    private final OrganizationMembershipRepository memberships = mock(OrganizationMembershipRepository.class);
    private final OrganizationAccessService access = new OrganizationAccessService(memberships);

    private final Organization organization = new Organization("Acme");
    private final UUID orgId = organization.getId();

    private OrganizationMembership membership(OrganizationRole role, MembershipStatus status) {
        User user = new User("Actor", "actor-" + UUID.randomUUID() + "@example.com", "hash");
        OrganizationMembership membership = new OrganizationMembership(user, organization, role, status);
        when(memberships.findByUserIdAndOrganizationId(user.getId(), orgId)).thenReturn(Optional.of(membership));
        return membership;
    }

    private static UUID idOf(OrganizationMembership membership) {
        return membership.getUser().getId();
    }

    private static void assertStatus(HttpStatus expected, Executable action) {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class, action);
        assertEquals(expected.value(), exception.getStatusCode().value());
    }

    // ----- owner-only actions ------------------------------------------------------------------------------

    @Test
    void ownerPassesOwnerOnlyCheck() {
        OrganizationMembership owner = membership(OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        assertSame(owner, access.requireOwner(idOf(owner), orgId));
    }

    @ParameterizedTest
    @EnumSource(value = OrganizationRole.class, names = {"ORGANIZATION_ADMIN", "ORGANIZATION_MEMBER"})
    void everyoneElseIsForbiddenFromOwnerOnlyActions(OrganizationRole role) {
        OrganizationMembership actor = membership(role, MembershipStatus.ACTIVE);
        assertStatus(HttpStatus.FORBIDDEN, () -> access.requireOwner(idOf(actor), orgId));
    }

    // ----- hotel management: owner or admin ----------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = OrganizationRole.class, names = {"ORGANIZATION_OWNER", "ORGANIZATION_ADMIN"})
    void ownersAndAdminsMayManageHotels(OrganizationRole role) {
        OrganizationMembership actor = membership(role, MembershipStatus.ACTIVE);
        assertSame(actor, access.requireHotelManager(idOf(actor), orgId));
    }

    @Test
    void plainMembersMayNotManageHotels() {
        OrganizationMembership member = membership(OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        assertStatus(HttpStatus.FORBIDDEN, () -> access.requireHotelManager(idOf(member), orgId));
    }

    // ----- status: only ACTIVE counts ---------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"INACTIVE", "INVITED", "SUSPENDED"})
    void nonActiveMembershipsAreNotFoundEvenForOwners(MembershipStatus status) {
        OrganizationMembership owner = membership(OrganizationRole.ORGANIZATION_OWNER, status);
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireOwner(idOf(owner), orgId));
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireHotelManager(idOf(owner), orgId));
    }

    // ----- tenant isolation -----------------------------------------------------------------------------------

    @Test
    void nonMembersAreNotFound() {
        UUID stranger = UUID.randomUUID();
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireOwner(stranger, orgId));
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireHotelManager(stranger, orgId));
    }

    @Test
    void aRoleInOneOrganizationGrantsNothingInAnother() {
        OrganizationMembership owner = membership(OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        UUID otherOrganization = UUID.randomUUID();

        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireOwner(idOf(owner), otherOrganization));
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireHotelManager(idOf(owner), otherOrganization));
    }
}
