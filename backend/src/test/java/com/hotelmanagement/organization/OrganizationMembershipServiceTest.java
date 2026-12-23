package com.hotelmanagement.organization;

import static com.hotelmanagement.organization.MembershipStatus.ACTIVE;
import static com.hotelmanagement.organization.MembershipStatus.INACTIVE;
import static com.hotelmanagement.organization.OrganizationRole.ORGANIZATION_ADMIN;
import static com.hotelmanagement.organization.OrganizationRole.ORGANIZATION_MEMBER;
import static com.hotelmanagement.organization.OrganizationRole.ORGANIZATION_OWNER;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class OrganizationMembershipServiceTest {

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final OrganizationMembershipRepository memberships = mock(OrganizationMembershipRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final OrganizationMembershipService service =
            new OrganizationMembershipService(
                    organizations, memberships, users, new OrganizationAccessService(memberships));

    private final Organization organization = new Organization("Acme");
    private final UUID orgId = organization.getId();

    OrganizationMembershipServiceTest() {
        when(organizations.findByIdForUpdate(orgId)).thenReturn(Optional.of(organization));
        when(memberships.saveAndFlush(any(OrganizationMembership.class))).thenAnswer(call -> call.getArgument(0));
        when(organizations.save(any(Organization.class))).thenAnswer(call -> call.getArgument(0));
    }

    /** Creates a membership in this organization and wires up the lookups the service performs. */
    private OrganizationMembership membership(OrganizationRole role, MembershipStatus status) {
        User user = new User("Member", "member-" + UUID.randomUUID() + "@example.com", "hash");
        OrganizationMembership membership = new OrganizationMembership(user, organization, role, status);
        when(memberships.findByUserIdAndOrganizationId(user.getId(), orgId)).thenReturn(Optional.of(membership));
        when(memberships.findByIdAndOrganizationId(membership.getId(), orgId)).thenReturn(Optional.of(membership));
        return membership;
    }

    private static void assertStatus(HttpStatus expected, Executable action) {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class, action);
        assertEquals(expected.value(), exception.getStatusCode().value());
    }

    // ----- add -----------------------------------------------------------------------------------

    @Test
    void ownerAddsExistingUserByEmailWithRequestedRole() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        User invitee = new User("Invitee", "invitee@example.com", "hash");
        when(users.findByEmail("invitee@example.com")).thenReturn(Optional.of(invitee));
        when(memberships.findByUserIdAndOrganizationId(invitee.getId(), orgId)).thenReturn(Optional.empty());

        OrganizationMembershipView view =
                service.add(owner.getUser().getId(), orgId, "  Invitee@Example.com ", ORGANIZATION_MEMBER);

        assertEquals(invitee.getId(), view.userId());
        assertEquals("invitee@example.com", view.email());   // the owner added them, so the owner may see the email
        assertEquals(orgId, view.organizationId());
        assertEquals(ORGANIZATION_MEMBER, view.role());
        assertEquals(ACTIVE, view.status());
    }

    @Test
    void adminCannotAddAdminOrOwner() {
        OrganizationMembership admin = membership(ORGANIZATION_ADMIN, ACTIVE);
        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.add(admin.getUser().getId(), orgId, "x@example.com", ORGANIZATION_ADMIN));
        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.add(admin.getUser().getId(), orgId, "x@example.com", ORGANIZATION_OWNER));
        verifyNoInteractions(users);
    }

    @Test
    void plainMemberCannotAddMembers() {
        OrganizationMembership member = membership(ORGANIZATION_MEMBER, ACTIVE);
        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.add(member.getUser().getId(), orgId, "x@example.com", ORGANIZATION_MEMBER));
    }

    @Test
    void duplicateMembershipIsRejected() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        User existing = new User("Existing", "existing@example.com", "hash");
        when(users.findByEmail("existing@example.com")).thenReturn(Optional.of(existing));
        when(memberships.findByUserIdAndOrganizationId(existing.getId(), orgId))
                .thenReturn(Optional.of(new OrganizationMembership(existing, organization, ORGANIZATION_MEMBER, ACTIVE)));

        assertStatus(HttpStatus.CONFLICT,
                () -> service.add(owner.getUser().getId(), orgId, "existing@example.com", ORGANIZATION_MEMBER));
        verify(memberships, never()).saveAndFlush(any(OrganizationMembership.class));
    }

    @Test
    void unknownEmailIsNotFound() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        when(users.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        assertStatus(HttpStatus.NOT_FOUND,
                () -> service.add(owner.getUser().getId(), orgId, "nobody@example.com", ORGANIZATION_MEMBER));
    }

    // ----- visibility --------------------------------------------------------------------------

    @Test
    void nonMemberSeesNotFound() {
        UUID stranger = UUID.randomUUID();
        when(memberships.findByUserIdAndOrganizationId(stranger, orgId)).thenReturn(Optional.empty());

        assertStatus(HttpStatus.NOT_FOUND, () -> service.list(stranger, orgId));
    }

    @Test
    void inactiveMemberSeesNotFound() {
        OrganizationMembership inactive = membership(ORGANIZATION_OWNER, INACTIVE);

        assertStatus(HttpStatus.NOT_FOUND, () -> service.list(inactive.getUser().getId(), orgId));
    }

    @Test
    void anyActiveMemberCanListMemberships() {
        OrganizationMembership member = membership(ORGANIZATION_MEMBER, ACTIVE);
        when(memberships.findByOrganizationIdOrderByCreatedAtAsc(orgId)).thenReturn(java.util.List.of(member));

        assertEquals(1, service.list(member.getUser().getId(), orgId).size());
    }

    @Test
    void theListShowsEveryMembersNameAndEmailAndEveryStatus() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        OrganizationMembership inactive = membership(ORGANIZATION_MEMBER, INACTIVE);
        OrganizationMembership suspended = membership(ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED);
        OrganizationMembership invited = membership(ORGANIZATION_ADMIN, MembershipStatus.INVITED);
        var all = java.util.List.of(owner, inactive, suspended, invited);
        when(memberships.findByOrganizationIdOrderByCreatedAtAsc(orgId)).thenReturn(all);

        var views = service.list(owner.getUser().getId(), orgId);

        assertEquals(java.util.List.of(ACTIVE, INACTIVE, MembershipStatus.SUSPENDED, MembershipStatus.INVITED),
                views.stream().map(OrganizationMembershipView::status).toList());
        for (int i = 0; i < all.size(); i++) {
            assertEquals(all.get(i).getUser().getId(), views.get(i).userId());
            assertEquals(all.get(i).getUser().getName(), views.get(i).name());
            assertEquals(all.get(i).getUser().getEmail(), views.get(i).email());
            assertEquals(orgId, views.get(i).organizationId());
        }
    }

    /** Lists one organization with an owner, an admin, a plain member and one membership per other status. */
    private java.util.List<OrganizationMembership> mixedOrganization() {
        var all = java.util.List.of(
                membership(ORGANIZATION_OWNER, ACTIVE),
                membership(ORGANIZATION_ADMIN, ACTIVE),
                membership(ORGANIZATION_MEMBER, ACTIVE),
                membership(ORGANIZATION_MEMBER, INACTIVE),
                membership(ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED),
                membership(ORGANIZATION_ADMIN, MembershipStatus.INVITED));
        when(memberships.findByOrganizationIdOrderByCreatedAtAsc(orgId)).thenReturn(all);
        return all;
    }

    private void assertAllNamesAndStatusesListed(
            java.util.List<OrganizationMembership> all, java.util.List<OrganizationMembershipView> views) {
        assertEquals(all.size(), views.size());
        for (int i = 0; i < all.size(); i++) {
            assertEquals(all.get(i).getUser().getName(), views.get(i).name());
            assertEquals(all.get(i).getStatus(), views.get(i).status());
            assertEquals(all.get(i).getRole(), views.get(i).role());
        }
        assertEquals(java.util.Set.of(ACTIVE, INACTIVE, MembershipStatus.SUSPENDED, MembershipStatus.INVITED),
                views.stream().map(OrganizationMembershipView::status).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void ownerSeesEveryNameAndEmail() {
        var all = mixedOrganization();

        var views = service.list(all.get(0).getUser().getId(), orgId);

        assertAllNamesAndStatusesListed(all, views);
        for (int i = 0; i < all.size(); i++) {
            assertEquals(all.get(i).getUser().getEmail(), views.get(i).email());
        }
    }

    @Test
    void adminSeesEveryNameAndEmail() {
        var all = mixedOrganization();

        var views = service.list(all.get(1).getUser().getId(), orgId);

        assertAllNamesAndStatusesListed(all, views);
        for (int i = 0; i < all.size(); i++) {
            assertEquals(all.get(i).getUser().getEmail(), views.get(i).email());
        }
    }

    @Test
    void plainMemberSeesEveryNameButNoEmail() {
        var all = mixedOrganization();

        var views = service.list(all.get(2).getUser().getId(), orgId);

        assertAllNamesAndStatusesListed(all, views);
        assertTrue(views.stream().allMatch(view -> view.email() == null), "no email may reach a plain member");
    }

    @Test
    void plainMemberGetsNoEmailFromTheSingleMembershipEndpointEither() {
        var all = mixedOrganization();

        var view = service.get(all.get(2).getUser().getId(), orgId, all.get(0).getId());

        assertEquals(all.get(0).getUser().getName(), view.name());
        assertNull(view.email());
    }

    @Test
    void ownerAndAdminGetTheEmailFromTheSingleMembershipEndpoint() {
        var all = mixedOrganization();

        assertEquals(all.get(2).getUser().getEmail(),
                service.get(all.get(0).getUser().getId(), orgId, all.get(2).getId()).email());
        assertEquals(all.get(2).getUser().getEmail(),
                service.get(all.get(1).getUser().getId(), orgId, all.get(2).getId()).email());
    }

    @Test
    void aDeactivatedOwnerOrAdminLosesBothAccessAndEmailVisibility() {
        OrganizationMembership formerAdmin = membership(ORGANIZATION_ADMIN, INACTIVE);

        assertStatus(HttpStatus.NOT_FOUND, () -> service.list(formerAdmin.getUser().getId(), orgId));
    }

    @Test
    void getAlsoCarriesNameAndEmail() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        OrganizationMembership member = membership(ORGANIZATION_MEMBER, ACTIVE);

        var got = service.get(owner.getUser().getId(), orgId, member.getId());

        assertEquals(member.getUser().getName(), got.name());
        assertEquals(member.getUser().getEmail(), got.email());
    }

    @Test
    void aMemberOfOneOrganizationCannotListAnotherOrganizationsMembers() {
        OrganizationMembership mine = membership(ORGANIZATION_OWNER, ACTIVE);   // owner of THIS organization only
        UUID otherOrg = UUID.randomUUID();                                      // no membership there

        assertStatus(HttpStatus.NOT_FOUND, () -> service.list(mine.getUser().getId(), otherOrg));

        verify(memberships, never()).findByOrganizationIdOrderByCreatedAtAsc(otherOrg);
    }

    // ----- role changes --------------------------------------------------------------------------

    @Test
    void adminCannotChangeOwnersRole() {
        OrganizationMembership admin = membership(ORGANIZATION_ADMIN, ACTIVE);
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.changeRole(admin.getUser().getId(), orgId, owner.getId(), ORGANIZATION_MEMBER));
    }

    @Test
    void adminCannotPromoteMemberToAdmin() {
        OrganizationMembership admin = membership(ORGANIZATION_ADMIN, ACTIVE);
        OrganizationMembership member = membership(ORGANIZATION_MEMBER, ACTIVE);

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.changeRole(admin.getUser().getId(), orgId, member.getId(), ORGANIZATION_ADMIN));
    }

    @Test
    void lastActiveOwnerCannotBeDemoted() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        when(memberships.countByOrganizationIdAndRoleAndStatus(orgId, ORGANIZATION_OWNER, ACTIVE)).thenReturn(1L);

        assertStatus(HttpStatus.CONFLICT,
                () -> service.changeRole(owner.getUser().getId(), orgId, owner.getId(), ORGANIZATION_ADMIN));
        assertEquals(ORGANIZATION_OWNER, owner.getRole());
    }

    @Test
    void ownerMayDemoteWhenAnotherActiveOwnerExists() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        when(memberships.countByOrganizationIdAndRoleAndStatus(orgId, ORGANIZATION_OWNER, ACTIVE)).thenReturn(2L);

        OrganizationMembershipView view =
                service.changeRole(owner.getUser().getId(), orgId, owner.getId(), ORGANIZATION_ADMIN);

        assertEquals(ORGANIZATION_ADMIN, view.role());
    }

    @Test
    void ownerCanPromoteMemberToOwner() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        OrganizationMembership member = membership(ORGANIZATION_MEMBER, ACTIVE);

        OrganizationMembershipView view =
                service.changeRole(owner.getUser().getId(), orgId, member.getId(), ORGANIZATION_OWNER);

        assertEquals(ORGANIZATION_OWNER, view.role());
    }

    // ----- status changes ------------------------------------------------------------------------

    @Test
    void statusMayOnlyBeActiveOrInactive() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> service.changeStatus(owner.getUser().getId(), orgId, owner.getId(), MembershipStatus.SUSPENDED));
    }

    @Test
    void adminCanDeactivateMember() {
        OrganizationMembership admin = membership(ORGANIZATION_ADMIN, ACTIVE);
        OrganizationMembership member = membership(ORGANIZATION_MEMBER, ACTIVE);

        OrganizationMembershipView view =
                service.changeStatus(admin.getUser().getId(), orgId, member.getId(), INACTIVE);

        assertEquals(INACTIVE, view.status());
    }

    @Test
    void lastActiveOwnerCannotBeDeactivated() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        when(memberships.countByOrganizationIdAndRoleAndStatus(orgId, ORGANIZATION_OWNER, ACTIVE)).thenReturn(1L);

        assertStatus(HttpStatus.CONFLICT,
                () -> service.changeStatus(owner.getUser().getId(), orgId, owner.getId(), INACTIVE));
    }

    // ----- removal -------------------------------------------------------------------------------

    @Test
    void lastActiveOwnerCannotBeRemoved() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        when(memberships.countByOrganizationIdAndRoleAndStatus(orgId, ORGANIZATION_OWNER, ACTIVE)).thenReturn(1L);

        assertStatus(HttpStatus.CONFLICT,
                () -> service.remove(owner.getUser().getId(), orgId, owner.getId()));
        verify(memberships, never()).delete(any(OrganizationMembership.class));
    }

    @Test
    void inactiveOwnerCanBeRemovedWithoutCheckingOwnerCount() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        OrganizationMembership inactiveOwner = membership(ORGANIZATION_OWNER, INACTIVE);

        service.remove(owner.getUser().getId(), orgId, inactiveOwner.getId());

        verify(memberships).delete(inactiveOwner);
    }

    @Test
    void adminCanRemoveMemberButNotAdmin() {
        OrganizationMembership admin = membership(ORGANIZATION_ADMIN, ACTIVE);
        OrganizationMembership member = membership(ORGANIZATION_MEMBER, ACTIVE);
        OrganizationMembership otherAdmin = membership(ORGANIZATION_ADMIN, ACTIVE);

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.remove(admin.getUser().getId(), orgId, otherAdmin.getId()));
        service.remove(admin.getUser().getId(), orgId, member.getId());

        verify(memberships).delete(member);
    }

    // ----- creation ------------------------------------------------------------------------------

    @Test
    void creatorBecomesActiveOwner() {
        User creator = new User("Creator", "creator@example.com", "hash");
        when(users.findById(creator.getId())).thenReturn(Optional.of(creator));

        OrganizationView view = service.createOrganization(creator.getId(), "  Harbor  ");

        assertEquals("Harbor", view.name());
        ArgumentCaptor<OrganizationMembership> captor = ArgumentCaptor.forClass(OrganizationMembership.class);
        verify(memberships).save(captor.capture());
        assertEquals(ORGANIZATION_OWNER, captor.getValue().getRole());
        assertEquals(ACTIVE, captor.getValue().getStatus());
        assertEquals(creator.getId(), captor.getValue().getUser().getId());
    }

    // ----- SUSPENDED is reserved for platform administration ---------------------------------------------

    @Test
    void ownerCannotReactivateASuspendedMembership() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        OrganizationMembership suspended = membership(ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED);

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.changeStatus(owner.getUser().getId(), orgId, suspended.getId(), ACTIVE));
        assertEquals(MembershipStatus.SUSPENDED, suspended.getStatus());
    }

    @Test
    void adminCannotReactivateASuspendedMembership() {
        OrganizationMembership admin = membership(ORGANIZATION_ADMIN, ACTIVE);
        OrganizationMembership suspended = membership(ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED);

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.changeStatus(admin.getUser().getId(), orgId, suspended.getId(), ACTIVE));
        assertEquals(MembershipStatus.SUSPENDED, suspended.getStatus());
    }

    @Test
    void suspendedMembershipRoleCannotBeChangedByOwnersOrAdmins() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        OrganizationMembership admin = membership(ORGANIZATION_ADMIN, ACTIVE);
        OrganizationMembership suspended = membership(ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED);

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.changeRole(owner.getUser().getId(), orgId, suspended.getId(), ORGANIZATION_ADMIN));
        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.changeRole(admin.getUser().getId(), orgId, suspended.getId(), ORGANIZATION_MEMBER));
        assertEquals(ORGANIZATION_MEMBER, suspended.getRole());
    }

    @Test
    void suspendedMembershipCannotBeRemovedByOwnersOrAdmins() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        OrganizationMembership admin = membership(ORGANIZATION_ADMIN, ACTIVE);
        OrganizationMembership suspended = membership(ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED);

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.remove(owner.getUser().getId(), orgId, suspended.getId()));
        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.remove(admin.getUser().getId(), orgId, suspended.getId()));
        verify(memberships, never()).delete(any(OrganizationMembership.class));
    }

    @Test
    void neitherOwnersNorAdminsCanSetSuspended() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        OrganizationMembership admin = membership(ORGANIZATION_ADMIN, ACTIVE);
        OrganizationMembership member = membership(ORGANIZATION_MEMBER, ACTIVE);

        assertStatus(HttpStatus.BAD_REQUEST, () -> service.changeStatus(
                owner.getUser().getId(), orgId, member.getId(), MembershipStatus.SUSPENDED));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.changeStatus(
                admin.getUser().getId(), orgId, member.getId(), MembershipStatus.SUSPENDED));
        assertEquals(ACTIVE, member.getStatus());
    }

    @Test
    void suspendedUserCannotBeReAddedToGetAroundTheSuspension() {
        OrganizationMembership owner = membership(ORGANIZATION_OWNER, ACTIVE);
        OrganizationMembership suspended = membership(ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED);
        when(users.findByEmail(suspended.getUser().getEmail())).thenReturn(Optional.of(suspended.getUser()));

        assertStatus(HttpStatus.CONFLICT, () -> service.add(
                owner.getUser().getId(), orgId, suspended.getUser().getEmail(), ORGANIZATION_MEMBER));
        verify(memberships, never()).saveAndFlush(any(OrganizationMembership.class));
    }
}
