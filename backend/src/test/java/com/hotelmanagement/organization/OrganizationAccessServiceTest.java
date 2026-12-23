package com.hotelmanagement.organization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hotelmanagement.auth.verification.EmailNotVerifiedException;
import com.hotelmanagement.user.User;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    // ----- shared checks used by membership management and invitations -------------------------------------

    @ParameterizedTest
    @EnumSource(OrganizationRole.class)
    void anyActiveMemberPassesTheAnyMemberCheck(OrganizationRole role) {
        OrganizationMembership actor = membership(role, MembershipStatus.ACTIVE);
        assertSame(actor, access.requireAnyActiveMember(idOf(actor), orgId));
    }

    @ParameterizedTest
    @EnumSource(value = OrganizationRole.class, names = {"ORGANIZATION_OWNER", "ORGANIZATION_ADMIN"})
    void ownersAndAdminsPassTheMembershipManagerCheck(OrganizationRole role) {
        OrganizationMembership actor = membership(role, MembershipStatus.ACTIVE);
        assertSame(actor, access.requireMembershipManager(idOf(actor), orgId));
    }

    @Test
    void plainMembersAreForbiddenFromMembershipManagement() {
        OrganizationMembership member = membership(OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        assertStatus(HttpStatus.FORBIDDEN, () -> access.requireMembershipManager(idOf(member), orgId));
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"INACTIVE", "INVITED", "SUSPENDED"})
    void nonActiveMembersAreNotFoundForEverySharedCheck(MembershipStatus status) {
        OrganizationMembership admin = membership(OrganizationRole.ORGANIZATION_ADMIN, status);
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireMembershipManager(idOf(admin), orgId));
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireAnyActiveMember(idOf(admin), orgId));
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireActiveMember(
                idOf(admin), orgId, EnumSet.allOf(OrganizationRole.class)));
    }

    @Test
    void nonMembersAreNotFoundForEverySharedCheck() {
        UUID stranger = UUID.randomUUID();
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireMembershipManager(stranger, orgId));
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireAnyActiveMember(stranger, orgId));
    }

    @Test
    void theGenericCheckUsesTheRoleSetItIsGiven() {
        OrganizationMembership admin = membership(OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        assertSame(admin, access.requireActiveMember(idOf(admin), orgId, EnumSet.of(OrganizationRole.ORGANIZATION_ADMIN)));
        assertStatus(HttpStatus.FORBIDDEN, () -> access.requireActiveMember(
                idOf(admin), orgId, EnumSet.of(OrganizationRole.ORGANIZATION_OWNER)));
    }

    @Test
    void aSharedCheckInOneOrganizationGrantsNothingInAnother() {
        OrganizationMembership owner = membership(OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        UUID otherOrganization = UUID.randomUUID();
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireMembershipManager(idOf(owner), otherOrganization));
        assertStatus(HttpStatus.NOT_FOUND, () -> access.requireAnyActiveMember(idOf(owner), otherOrganization));
    }

    // ----- which roles may be assigned or managed ------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({
            "ORGANIZATION_OWNER,  ORGANIZATION_OWNER,  true",
            "ORGANIZATION_OWNER,  ORGANIZATION_ADMIN,  true",
            "ORGANIZATION_OWNER,  ORGANIZATION_MEMBER, true",
            "ORGANIZATION_ADMIN,  ORGANIZATION_OWNER,  false",
            "ORGANIZATION_ADMIN,  ORGANIZATION_ADMIN,  false",
            "ORGANIZATION_ADMIN,  ORGANIZATION_MEMBER, true",
            "ORGANIZATION_MEMBER, ORGANIZATION_OWNER,  false",
            "ORGANIZATION_MEMBER, ORGANIZATION_ADMIN,  false",
            "ORGANIZATION_MEMBER, ORGANIZATION_MEMBER, false"})
    void roleAssignmentMatrix(OrganizationRole actor, OrganizationRole target, boolean allowed) {
        assertEquals(allowed, OrganizationAccessService.mayAssign(actor, target));
    }

    @ParameterizedTest
    @CsvSource({
            "ORGANIZATION_OWNER,  ORGANIZATION_OWNER,  true",
            "ORGANIZATION_OWNER,  ORGANIZATION_ADMIN,  true",
            "ORGANIZATION_OWNER,  ORGANIZATION_MEMBER, true",
            "ORGANIZATION_ADMIN,  ORGANIZATION_OWNER,  false",
            "ORGANIZATION_ADMIN,  ORGANIZATION_ADMIN,  false",
            "ORGANIZATION_ADMIN,  ORGANIZATION_MEMBER, true",
            "ORGANIZATION_MEMBER, ORGANIZATION_OWNER,  false",
            "ORGANIZATION_MEMBER, ORGANIZATION_ADMIN,  false",
            "ORGANIZATION_MEMBER, ORGANIZATION_MEMBER, false"})
    void roleManagementMatrix(OrganizationRole actor, OrganizationRole target, boolean allowed) {
        assertEquals(allowed, OrganizationAccessService.mayManage(actor, target));
    }

    @Test
    void adminMayAssignOnlyTheMemberRole() {
        assertTrue(OrganizationAccessService.mayAssign(
                OrganizationRole.ORGANIZATION_ADMIN, OrganizationRole.ORGANIZATION_MEMBER));
        assertFalse(OrganizationAccessService.mayAssign(
                OrganizationRole.ORGANIZATION_ADMIN, OrganizationRole.ORGANIZATION_ADMIN));
        assertFalse(OrganizationAccessService.mayAssign(
                OrganizationRole.ORGANIZATION_ADMIN, OrganizationRole.ORGANIZATION_OWNER));
    }

    @Test
    void requireCanAssignThrows403WithTheExistingMessage() {
        OrganizationMembership admin = membership(OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        OrganizationMembership owner = membership(OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);

        access.requireCanAssign(admin, OrganizationRole.ORGANIZATION_MEMBER);
        access.requireCanAssign(owner, OrganizationRole.ORGANIZATION_OWNER);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> access.requireCanAssign(admin, OrganizationRole.ORGANIZATION_ADMIN));
        assertEquals(403, exception.getStatusCode().value());
        assertEquals("Organization admins can only assign the member role", exception.getReason());
    }

    @Test
    void requireCanManageThrows403WithTheExistingMessage() {
        OrganizationMembership admin = membership(OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        OrganizationMembership owner = membership(OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        OrganizationMembership member = membership(OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);

        access.requireCanManage(admin, member);
        access.requireCanManage(owner, admin);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> access.requireCanManage(admin, owner));
        assertEquals(403, exception.getStatusCode().value());
        assertEquals("Organization admins can only manage members", exception.getReason());
    }

    // ----- the actor's own account -------------------------------------------------------------------------

    @Test
    void aVerifiedActorPassesTheEmailCheck() {
        User actor = new User("Actor", "verified@example.com", "hash");
        actor.markEmailVerified(Instant.parse("2026-12-23T00:00:00Z"));
        access.requireVerifiedEmail(actor);
    }

    @Test
    void anUnverifiedActorIsRejected() {
        User actor = new User("Actor", "unverified@example.com", "hash");
        assertThrows(EmailNotVerifiedException.class, () -> access.requireVerifiedEmail(actor));
    }

    @Test
    void aMissingActorIsAProgrammingErrorNotAVerificationError() {
        assertThrows(NullPointerException.class, () -> access.requireVerifiedEmail(null));
    }
}
