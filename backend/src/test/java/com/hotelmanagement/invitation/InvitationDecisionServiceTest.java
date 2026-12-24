package com.hotelmanagement.invitation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditEventRepository;
import com.hotelmanagement.audit.AuditSubjectType;
import com.hotelmanagement.auth.verification.EmailNotVerifiedException;
import com.hotelmanagement.common.DatabaseTime;
import com.hotelmanagement.organization.MembershipStatus;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationAccessService;
import com.hotelmanagement.organization.OrganizationMembership;
import com.hotelmanagement.organization.OrganizationMembershipRepository;
import com.hotelmanagement.organization.OrganizationRepository;
import com.hotelmanagement.organization.OrganizationRole;
import com.hotelmanagement.testsupport.FakeEmailSender;
import com.hotelmanagement.testsupport.MutableClock;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

/**
 * Accept and decline in InvitationService, with mocked repositories, a fake mail sender and a movable clock. Real
 * locks and races are covered against PostgreSQL by InvitationDecisionIntegrationTest and
 * InvitationDecisionLockWaitIntegrationTest; here the ORDER of lock, time read and commit is recorded, and every
 * rule is checked in isolation.
 */
class InvitationDecisionServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-24T12:00:00Z");

    private UserRepository users;
    private OrganizationRepository organizations;
    private OrganizationMembershipRepository memberships;
    private OrganizationInvitationRepository invitations;
    private AuditEventRepository audits;
    private FakeEmailSender sender;
    private MutableClock clock;
    private List<String> events;
    private InvitationService service;

    private Organization org;
    private UUID orgId;
    private User owner;
    private User admin;
    private User invitee;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        organizations = mock(OrganizationRepository.class);
        memberships = mock(OrganizationMembershipRepository.class);
        invitations = mock(OrganizationInvitationRepository.class);
        audits = mock(AuditEventRepository.class);
        sender = new FakeEmailSender();
        clock = new MutableClock(T0);
        events = new ArrayList<>();
        sender.beforeSend(message -> events.add("email"));

        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        doAnswer(call -> { events.add("commit"); return null; }).when(tm).commit(any());
        doAnswer(call -> { events.add("rollback"); return null; }).when(tm).rollback(any());
        DatabaseTime time = () -> { events.add("now"); return clock.instant(); };

        service = new InvitationService(organizations, memberships, invitations, users, audits,
                new OrganizationAccessService(memberships), sender, time, tm, "https://app.example.test/");

        org = new Organization("Acme Hotels");
        orgId = org.getId();
        when(organizations.findByIdForUpdate(orgId)).thenAnswer(call -> {
            events.add("org-lock");
            return Optional.of(org);
        });
        when(invitations.saveAndFlush(any(OrganizationInvitation.class))).thenAnswer(call -> call.getArgument(0));
        when(memberships.saveAndFlush(any(OrganizationMembership.class))).thenAnswer(call -> call.getArgument(0));

        owner = member("Olivia Owner", "owner@example.com", OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        admin = member("Adam Admin", "admin@example.com", OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        invitee = verifiedUser("Ivy Invitee", "ivy@example.com");
        register(invitee);
    }

    // ---- fixtures ----

    private static User verifiedUser(String name, String email) {
        User user = new User(name, email, "placeholder");
        user.markEmailVerified(T0.minus(Duration.ofDays(1)));
        return user;
    }

    private void register(User user) {
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
    }

    private User member(String name, String email, OrganizationRole role, MembershipStatus status) {
        User user = verifiedUser(name, email);
        register(user);
        membershipOf(user, role, status);
        return user;
    }

    private OrganizationMembership membershipOf(User user, OrganizationRole role, MembershipStatus status) {
        OrganizationMembership membership = new OrganizationMembership(user, org, role, status);
        when(memberships.findByUserIdAndOrganizationId(user.getId(), orgId)).thenReturn(Optional.of(membership));
        return membership;
    }

    /** A stored PENDING invitation sent at T0 to {@link #invitee}; findable by its invited user and lockable. */
    private OrganizationInvitation invitation(User inviter, OrganizationRole role) {
        OrganizationInvitation invitation = OrganizationInvitation.create(org, invitee, role, inviter, T0);
        when(invitations.findOrganizationIdByIdAndInvitedUserId(invitation.getId(), invitee.getId()))
                .thenReturn(Optional.of(orgId));
        when(invitations.findByIdAndOrganizationIdForUpdate(invitation.getId(), orgId)).thenAnswer(call -> {
            events.add("invitation-lock");
            return Optional.of(invitation);
        });
        return invitation;
    }

    private OrganizationInvitation memberInvitation() {
        return invitation(admin, OrganizationRole.ORGANIZATION_MEMBER);
    }

    private static ResponseStatusException status(Throwable thrown) {
        return assertInstanceOf(ResponseStatusException.class, thrown);
    }

    private List<AuditEvent> savedAudits(int expected) {
        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits, times(expected)).save(captor.capture());
        return captor.getAllValues();
    }

    private void assertNothingWritten() {
        verify(invitations, never()).saveAndFlush(any());
        verify(memberships, never()).saveAndFlush(any());
        verify(audits, never()).save(any());
        assertTrue(sender.sent().isEmpty());
    }

    private void assertNoLockWasTaken() {
        assertFalse(events.contains("org-lock"), events.toString());
        assertFalse(events.contains("invitation-lock"), events.toString());
        assertFalse(events.contains("now"), events.toString());
    }

    /** The state change was committed: a commit happened AFTER the time was read (the pre-check commit is earlier). */
    private void assertCommittedAfterTimeWasRead() {
        assertTrue(events.lastIndexOf("commit") > events.indexOf("now"), events.toString());
        assertFalse(events.contains("rollback"), events.toString());
    }

    private void assertRolledBackAfterLocks() {
        assertTrue(events.lastIndexOf("rollback") > events.indexOf("org-lock"), events.toString());
        assertTrue(events.lastIndexOf("commit") < events.indexOf("org-lock"), events.toString());
    }

    private static void assertNoAddressesInAudit(List<AuditEvent> trail) {
        for (AuditEvent event : trail) {
            if (event.getDetails() == null) {
                continue;
            }
            for (var entry : event.getDetails().entrySet()) {
                assertFalse(entry.getKey().toLowerCase().contains("email"), entry.getKey());
                assertFalse(String.valueOf(entry.getValue()).contains("@"), entry.getKey());
            }
        }
    }

    // =========================================================================================== accept: success

    @Test
    void acceptCreatesAnActiveMembershipWithTheInvitedRoleAndClosesTheInvitation() {
        OrganizationInvitation invitation = invitation(owner, OrganizationRole.ORGANIZATION_ADMIN);
        clock.advance(Duration.ofHours(3));

        InvitationDecisionView view = service.accept(invitee.getId(), invitation.getId());

        ArgumentCaptor<OrganizationMembership> saved = ArgumentCaptor.forClass(OrganizationMembership.class);
        verify(memberships).saveAndFlush(saved.capture());
        OrganizationMembership membership = saved.getValue();
        assertEquals(invitee.getId(), membership.getUser().getId());
        assertEquals(orgId, membership.getOrganization().getId());
        assertEquals(OrganizationRole.ORGANIZATION_ADMIN, membership.getRole());
        assertEquals(MembershipStatus.ACTIVE, membership.getStatus());

        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
        assertEquals(T0.plus(Duration.ofHours(3)), invitation.getClosedAt());
        assertEquals(membership.getId(), invitation.getMembership().getId());

        assertEquals(invitation.getId(), view.invitationId());
        assertEquals(InvitationStatus.ACCEPTED, view.status());
        assertEquals(orgId, view.organizationId());
        assertEquals("Acme Hotels", view.organizationName());
        assertEquals(OrganizationRole.ORGANIZATION_ADMIN, view.role());
        assertEquals(membership.getId(), view.membershipId());
        assertEquals("ACTIVE", view.membershipStatus());
        assertFalse(view.reactivated());
        assertEquals(invitation.getClosedAt(), view.closedAt());
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void acceptAuditsTheMembershipAndTheInvitationWithoutAnyAddress() {
        OrganizationInvitation invitation = memberInvitation();

        service.accept(invitee.getId(), invitation.getId());

        List<AuditEvent> trail = savedAudits(2);
        assertEquals(AuditAction.MEMBERSHIP_CREATED, trail.get(0).getAction());
        assertEquals(AuditSubjectType.MEMBERSHIP, trail.get(0).getSubjectType());
        assertEquals(AuditAction.INVITATION_ACCEPTED, trail.get(1).getAction());
        assertEquals(AuditSubjectType.INVITATION, trail.get(1).getSubjectType());
        assertEquals(invitation.getId(), trail.get(1).getSubjectId());
        for (AuditEvent event : trail) {
            assertEquals(invitee.getId(), event.getActorUserId());
            assertEquals(orgId, event.getOrganizationId());
            assertEquals(T0, event.getOccurredAt());
        }
        assertEquals("ORGANIZATION_MEMBER", trail.get(1).getDetails().get("role"));
        assertEquals(false, trail.get(1).getDetails().get("reactivated"));
        assertNoAddressesInAudit(trail);
    }

    @Test
    void acceptLocksTheOrganizationThenTheInvitationAndOnlyThenReadsTheTime() {
        OrganizationInvitation invitation = memberInvitation();

        service.accept(invitee.getId(), invitation.getId());

        int org = events.indexOf("org-lock");
        int inv = events.indexOf("invitation-lock");
        int now = events.indexOf("now");
        assertTrue(org >= 0 && org < inv && inv < now, events.toString());
        assertEquals(1, events.stream().filter("org-lock"::equals).count());
        assertTrue(events.lastIndexOf("commit") > now, events.toString());
        verify(invitations, never()).findByIdForUpdate(any());
    }

    @Test
    void acceptReactivatesAnInactiveMembershipWithTheInvitedRole() {
        OrganizationMembership inactive = membershipOf(invitee, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE);
        OrganizationInvitation invitation = invitation(owner, OrganizationRole.ORGANIZATION_ADMIN);

        InvitationDecisionView view = service.accept(invitee.getId(), invitation.getId());

        assertEquals(MembershipStatus.ACTIVE, inactive.getStatus());
        assertEquals(OrganizationRole.ORGANIZATION_ADMIN, inactive.getRole());
        verify(memberships).saveAndFlush(inactive);
        assertTrue(view.reactivated());
        assertEquals(inactive.getId(), view.membershipId());
        assertEquals(inactive.getId(), invitation.getMembership().getId());
        List<AuditEvent> trail = savedAudits(2);
        assertEquals(AuditAction.MEMBERSHIP_REACTIVATED, trail.get(0).getAction());
        assertEquals(AuditAction.INVITATION_ACCEPTED, trail.get(1).getAction());
        assertEquals(true, trail.get(1).getDetails().get("reactivated"));
        assertNoAddressesInAudit(trail);
    }

    @Test
    void anAdminsInvitationMayReactivateAnInactiveMember() {
        OrganizationMembership inactive = membershipOf(invitee, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE);
        OrganizationInvitation invitation = memberInvitation();

        service.accept(invitee.getId(), invitation.getId());

        assertEquals(MembershipStatus.ACTIVE, inactive.getStatus());
        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
    }

    @Test
    void acceptIsStillPossibleOneMomentBeforeExpiry() {
        OrganizationInvitation invitation = memberInvitation();
        clock.set(invitation.getExpiresAt().minusMillis(1));

        service.accept(invitee.getId(), invitation.getId());

        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
    }

    // =========================================================================================== accept: who may

    @Test
    void anotherUsersInvitationIsNotFoundAndNothingIsLocked() {
        OrganizationInvitation invitation = memberInvitation();
        User stranger = verifiedUser("Sam Stranger", "sam@example.com");
        register(stranger);

        ResponseStatusException refused = status(assertThrows(ResponseStatusException.class,
                () -> service.accept(stranger.getId(), invitation.getId())));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertNoLockWasTaken();
        assertNothingWritten();
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    @Test
    void anUnknownInvitationLooksExactlyLikeSomeoneElsesInvitation() {
        ResponseStatusException unknown = assertThrows(ResponseStatusException.class,
                () -> service.accept(invitee.getId(), UUID.randomUUID()));
        OrganizationInvitation invitation = memberInvitation();
        User stranger = verifiedUser("Sam Stranger", "sam@example.com");
        register(stranger);
        ResponseStatusException someoneElses = assertThrows(ResponseStatusException.class,
                () -> service.accept(stranger.getId(), invitation.getId()));

        assertEquals(unknown.getStatusCode(), someoneElses.getStatusCode());
        assertEquals(unknown.getReason(), someoneElses.getReason());
    }

    @Test
    void anInviteeWhoseEmailIsNotVerifiedMustVerifyFirstAndNothingIsLocked() {
        OrganizationInvitation invitation = memberInvitation();
        User unverified = spy(invitee);
        doReturn(false).when(unverified).isEmailVerified();
        when(users.findById(invitee.getId())).thenReturn(Optional.of(unverified));

        assertThrows(EmailNotVerifiedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertNoLockWasTaken();
        assertNothingWritten();
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    @Test
    void theVerifiedEmailIsCheckedAgainUnderTheLocks() {
        OrganizationInvitation invitation = memberInvitation();
        User unverifiedLater = spy(invitee);
        doReturn(false).when(unverifiedLater).isEmailVerified();
        when(users.findById(invitee.getId())).thenReturn(Optional.of(invitee), Optional.of(unverifiedLater));

        assertThrows(EmailNotVerifiedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertTrue(events.contains("org-lock"), events.toString());
        assertNothingWritten();
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    @Test
    void aDeactivatedInviteeGetsNotFound() {
        OrganizationInvitation invitation = memberInvitation();
        User inactive = spy(invitee);
        doReturn(false).when(inactive).isActive();
        when(users.findById(invitee.getId())).thenReturn(Optional.of(inactive));

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.accept(invitee.getId(), invitation.getId()));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertNoLockWasTaken();
        assertNothingWritten();
    }

    @Test
    void anInvitationForAnEmailTheUserNoLongerHasIsNotFoundAndChangesNothing() {
        OrganizationInvitation invitation = memberInvitation();
        User changed = spy(invitee);
        doReturn("new-address@example.com").when(changed).getEmail();
        when(users.findById(invitee.getId())).thenReturn(Optional.of(changed));

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.accept(invitee.getId(), invitation.getId()));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertNothingWritten();
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertRolledBackAfterLocks();
    }

    @Test
    void theEmailComparisonIgnoresCaseAndSurroundingSpaces() {
        OrganizationInvitation invitation = memberInvitation();
        User shouting = spy(invitee);
        doReturn("  IVY@Example.COM ").when(shouting).getEmail();
        when(users.findById(invitee.getId())).thenReturn(Optional.of(shouting));

        service.accept(invitee.getId(), invitation.getId());

        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
    }

    // =========================================================================================== accept: invitation state

    @Test
    void anInvitationPastItsExpiryIsMarkedExpiredAndTheMarkerIsCommittedBeforeTheError() {
        OrganizationInvitation invitation = memberInvitation();
        clock.set(invitation.getExpiresAt().plusSeconds(1));

        assertThrows(InvitationExpiredException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertEquals(InvitationStatus.EXPIRED, invitation.getStatus());
        List<AuditEvent> trail = savedAudits(1);
        assertEquals(AuditAction.INVITATION_EXPIRED, trail.get(0).getAction());
        assertNull(trail.get(0).getActorUserId());
        verify(memberships, never()).saveAndFlush(any());
        assertCommittedAfterTimeWasRead();
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void expiryIsInclusiveSoAtExactlyTheExpiryTimeItIsExpired() {
        OrganizationInvitation invitation = memberInvitation();
        clock.set(invitation.getExpiresAt());

        assertThrows(InvitationExpiredException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertEquals(InvitationStatus.EXPIRED, invitation.getStatus());
        verify(memberships, never()).saveAndFlush(any());
    }

    @Test
    void anInvitationAlreadyMarkedExpiredIsStillGone() {
        OrganizationInvitation invitation = memberInvitation();
        clock.set(invitation.getExpiresAt().plusSeconds(1));
        invitation.markExpired(clock.instant());

        assertThrows(InvitationExpiredException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertNothingWritten();
    }

    @Test
    void anAcceptedInvitationCannotBeAcceptedAgain() {
        OrganizationInvitation invitation = memberInvitation();
        invitation.accept(T0.plusSeconds(5), new OrganizationMembership(
                invitee, org, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE));

        assertThrows(InvitationNotPendingException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertNothingWritten();
    }

    @Test
    void aDeclinedInvitationCannotBeAccepted() {
        OrganizationInvitation invitation = memberInvitation();
        invitation.decline(T0.plusSeconds(5));

        assertThrows(InvitationNotPendingException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertNothingWritten();
    }

    @Test
    void aCancelledInvitationCannotBeAccepted() {
        OrganizationInvitation invitation = memberInvitation();
        invitation.cancel(T0.plusSeconds(5), admin);

        assertThrows(InvitationNotPendingException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertNothingWritten();
    }

    @Test
    void aSystemCancelledInvitationCannotBeAccepted() {
        OrganizationInvitation invitation = memberInvitation();
        invitation.cancelBySystem(T0.plusSeconds(5));

        assertThrows(InvitationNotPendingException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertNothingWritten();
    }

    // =========================================================================================== accept: inviter re-check

    private void assertCancelledBySystemAndCommitted(OrganizationInvitation invitation, String reason) {
        assertEquals(InvitationStatus.CANCELLED, invitation.getStatus());
        assertTrue(invitation.isCancelledBySystem());
        assertNull(invitation.getCancelledBy());
        List<AuditEvent> trail = savedAudits(1);
        assertEquals(AuditAction.INVITATION_CANCELLED, trail.get(0).getAction());
        assertNull(trail.get(0).getActorUserId());
        assertEquals("SYSTEM", trail.get(0).getDetails().get("initiator"));
        assertEquals(reason, trail.get(0).getDetails().get("reason"));
        verify(memberships, never()).saveAndFlush(any());
        assertCommittedAfterTimeWasRead();
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void ifTheInviterWasRemovedTheInvitationIsCancelledBySystemAndTheCancellationIsCommitted() {
        OrganizationInvitation invitation = memberInvitation();
        when(memberships.findByUserIdAndOrganizationId(admin.getId(), orgId)).thenReturn(Optional.empty());

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertCancelledBySystemAndCommitted(invitation, "INVITER_NOT_AUTHORIZED");
    }

    @Test
    void ifTheInviterWasDeactivatedTheInvitationIsCancelledBySystem() {
        OrganizationInvitation invitation = memberInvitation();
        User inactive = spy(admin);
        doReturn(false).when(inactive).isActive();
        when(users.findById(admin.getId())).thenReturn(Optional.of(inactive));

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertCancelledBySystemAndCommitted(invitation, "INVITER_NOT_AUTHORIZED");
    }

    @Test
    void ifTheInviterIsNoLongerVerifiedTheInvitationIsCancelledBySystem() {
        OrganizationInvitation invitation = memberInvitation();
        User unverified = spy(admin);
        doReturn(false).when(unverified).isEmailVerified();
        when(users.findById(admin.getId())).thenReturn(Optional.of(unverified));

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertCancelledBySystemAndCommitted(invitation, "INVITER_NOT_AUTHORIZED");
    }

    @Test
    void ifTheInviterNoLongerExistsTheInvitationIsCancelledBySystem() {
        OrganizationInvitation invitation = memberInvitation();
        when(users.findById(admin.getId())).thenReturn(Optional.empty());

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertCancelledBySystemAndCommitted(invitation, "INVITER_NOT_AUTHORIZED");
    }

    @Test
    void ifTheInviterWasMadeInactiveInTheOrganizationTheInvitationIsCancelledBySystem() {
        OrganizationInvitation invitation = memberInvitation();
        membershipOf(admin, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.INACTIVE);

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertCancelledBySystemAndCommitted(invitation, "INVITER_NOT_AUTHORIZED");
    }

    @Test
    void ifTheInviterWasSuspendedTheInvitationIsCancelledBySystem() {
        OrganizationInvitation invitation = memberInvitation();
        membershipOf(admin, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.SUSPENDED);

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertCancelledBySystemAndCommitted(invitation, "INVITER_NOT_AUTHORIZED");
    }

    @Test
    void ifTheInviterWasDemotedBelowTheInvitedRoleTheInvitationIsCancelledBySystem() {
        OrganizationInvitation invitation = invitation(owner, OrganizationRole.ORGANIZATION_ADMIN);
        membershipOf(owner, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);   // an admin may not assign ADMIN

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertCancelledBySystemAndCommitted(invitation, "INVITER_NOT_AUTHORIZED");
    }

    @Test
    void anOwnerInviterWhoBecameAnAdminMayStillHaveTheirMemberInvitationAccepted() {
        OrganizationInvitation invitation = invitation(owner, OrganizationRole.ORGANIZATION_MEMBER);
        membershipOf(owner, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);

        service.accept(invitee.getId(), invitation.getId());

        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
    }

    @Test
    void anAdminMayNotReactivateAnInactiveMembershipWhoseRoleChangedToAdmin() {
        OrganizationInvitation invitation = memberInvitation();
        membershipOf(invitee, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.INACTIVE);

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertCancelledBySystemAndCommitted(invitation, "INVITER_CANNOT_MANAGE_MEMBERSHIP");
    }

    @Test
    void anOwnersInvitationMayReactivateAnInactiveAdmin() {
        OrganizationMembership inactive = membershipOf(invitee, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.INACTIVE);
        OrganizationInvitation invitation = invitation(owner, OrganizationRole.ORGANIZATION_MEMBER);

        service.accept(invitee.getId(), invitation.getId());

        assertEquals(MembershipStatus.ACTIVE, inactive.getStatus());
        assertEquals(OrganizationRole.ORGANIZATION_MEMBER, inactive.getRole());
    }

    // =========================================================================================== accept: membership state

    @Test
    void anExistingActiveMembershipCancelsTheInvitationBySystemAndReportsAlreadyMember() {
        OrganizationInvitation invitation = memberInvitation();
        OrganizationMembership active = membershipOf(invitee, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);

        assertThrows(AlreadyMemberException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertCancelledBySystemAndCommitted(invitation, "ALREADY_MEMBER");
        assertEquals(MembershipStatus.ACTIVE, active.getStatus());
        assertEquals(OrganizationRole.ORGANIZATION_MEMBER, active.getRole());
    }

    @Test
    void anActiveOwnerIsNeverTouchedByAnInvitationToALowerRole() {
        OrganizationInvitation invitation = memberInvitation();
        OrganizationMembership ownerMembership = membershipOf(invitee, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);

        assertThrows(AlreadyMemberException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertEquals(OrganizationRole.ORGANIZATION_OWNER, ownerMembership.getRole());
        assertEquals(MembershipStatus.ACTIVE, ownerMembership.getStatus());
    }

    @Test
    void aLegacyInvitedMembershipIsTreatedAsAlreadyMember() {
        OrganizationInvitation invitation = memberInvitation();
        OrganizationMembership legacy = membershipOf(invitee, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INVITED);

        assertThrows(AlreadyMemberException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertEquals(MembershipStatus.INVITED, legacy.getStatus());
        assertCancelledBySystemAndCommitted(invitation, "ALREADY_MEMBER");
    }

    @Test
    void aSuspendedMembershipIsNeverChangedAndTheInvitationStaysPending() {
        OrganizationInvitation invitation = memberInvitation();
        OrganizationMembership suspended = membershipOf(invitee, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED);

        assertThrows(MembershipSuspendedException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        assertEquals(MembershipStatus.SUSPENDED, suspended.getStatus());
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertNothingWritten();
        assertRolledBackAfterLocks();
    }

    @Test
    void aDuplicateMembershipCaughtByTheDatabaseIsReportedAsAlreadyMember() {
        OrganizationInvitation invitation = memberInvitation();
        when(memberships.saveAndFlush(any(OrganizationMembership.class)))
                .thenThrow(new DataIntegrityViolationException("organization_memberships_user_org_unique"));

        assertThrows(AlreadyMemberException.class, () -> service.accept(invitee.getId(), invitation.getId()));

        verify(audits, never()).save(any());
        assertRolledBackAfterLocks();
    }

    @Test
    void acceptNeverTouchesTheMailSenderOrOtherOrganizations() {
        OrganizationInvitation invitation = memberInvitation();

        service.accept(invitee.getId(), invitation.getId());

        assertTrue(sender.sent().isEmpty());
        verify(invitations, never()).findByIdAndOrganizationId(any(), any());
        verify(organizations, times(1)).findByIdForUpdate(orgId);
        verify(organizations, never()).findById(any());
    }

    @Test
    void nullArgumentsAreRejectedBeforeAnythingHappens() {
        assertThrows(NullPointerException.class, () -> service.accept(null, UUID.randomUUID()));
        assertThrows(NullPointerException.class, () -> service.accept(invitee.getId(), null));
        assertThrows(NullPointerException.class, () -> service.decline(null, UUID.randomUUID()));
        assertThrows(NullPointerException.class, () -> service.decline(invitee.getId(), null));
        assertNoLockWasTaken();
    }

    // =========================================================================================== decline

    @Test
    void declineClosesTheInvitationAtTheDatabaseTimeAndCreatesNoMembership() {
        OrganizationInvitation invitation = memberInvitation();
        clock.advance(Duration.ofHours(2));

        InvitationDecisionView view = service.decline(invitee.getId(), invitation.getId());

        assertEquals(InvitationStatus.DECLINED, invitation.getStatus());
        assertEquals(T0.plus(Duration.ofHours(2)), invitation.getClosedAt());
        assertNull(invitation.getMembership());
        assertEquals(InvitationStatus.DECLINED, view.status());
        assertEquals(invitation.getId(), view.invitationId());
        assertEquals(orgId, view.organizationId());
        assertEquals("Acme Hotels", view.organizationName());
        assertEquals(OrganizationRole.ORGANIZATION_MEMBER, view.role());
        assertNull(view.membershipId());
        assertNull(view.membershipStatus());
        assertFalse(view.reactivated());
        assertEquals(invitation.getClosedAt(), view.closedAt());
        verify(memberships, never()).saveAndFlush(any());
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void declineAuditsOneEventWithoutAnyAddress() {
        OrganizationInvitation invitation = memberInvitation();

        service.decline(invitee.getId(), invitation.getId());

        List<AuditEvent> trail = savedAudits(1);
        assertEquals(AuditAction.INVITATION_DECLINED, trail.get(0).getAction());
        assertEquals(invitee.getId(), trail.get(0).getActorUserId());
        assertEquals(orgId, trail.get(0).getOrganizationId());
        assertEquals(invitation.getId(), trail.get(0).getSubjectId());
        assertEquals("ORGANIZATION_MEMBER", trail.get(0).getDetails().get("role"));
        assertNoAddressesInAudit(trail);
    }

    @Test
    void declineUsesTheSameLockOrderAndReadsTheTimeAfterTheLocks() {
        OrganizationInvitation invitation = memberInvitation();

        service.decline(invitee.getId(), invitation.getId());

        int org = events.indexOf("org-lock");
        int inv = events.indexOf("invitation-lock");
        int now = events.indexOf("now");
        assertTrue(org >= 0 && org < inv && inv < now, events.toString());
        assertTrue(events.lastIndexOf("commit") > now, events.toString());
        verify(invitations, never()).findByIdForUpdate(any());
    }

    @Test
    void declineDoesNotRequireAVerifiedEmail() {
        OrganizationInvitation invitation = memberInvitation();
        User unverified = spy(invitee);
        doReturn(false).when(unverified).isEmailVerified();
        when(users.findById(invitee.getId())).thenReturn(Optional.of(unverified));

        service.decline(invitee.getId(), invitation.getId());

        assertEquals(InvitationStatus.DECLINED, invitation.getStatus());
    }

    @Test
    void declineDoesNotCareWhetherTheInviterIsStillAllowedToInvite() {
        OrganizationInvitation invitation = memberInvitation();
        when(memberships.findByUserIdAndOrganizationId(admin.getId(), orgId)).thenReturn(Optional.empty());

        service.decline(invitee.getId(), invitation.getId());

        assertEquals(InvitationStatus.DECLINED, invitation.getStatus());
    }

    @Test
    void declineNeverChangesAnyMembership() {
        OrganizationMembership suspended = membershipOf(invitee, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED);
        OrganizationInvitation invitation = memberInvitation();

        service.decline(invitee.getId(), invitation.getId());

        assertEquals(MembershipStatus.SUSPENDED, suspended.getStatus());
        verify(memberships, never()).saveAndFlush(any());
    }

    @Test
    void anotherUsersInvitationCannotBeDeclinedAndNothingIsLocked() {
        OrganizationInvitation invitation = memberInvitation();
        User stranger = verifiedUser("Sam Stranger", "sam@example.com");
        register(stranger);

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.decline(stranger.getId(), invitation.getId()));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertNoLockWasTaken();
        assertNothingWritten();
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    @Test
    void anUnknownInvitationCannotBeDeclined() {
        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.decline(invitee.getId(), UUID.randomUUID()));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertNoLockWasTaken();
    }

    @Test
    void declineOfAnInvitationForAnEmailTheUserNoLongerHasIsNotFound() {
        OrganizationInvitation invitation = memberInvitation();
        User changed = spy(invitee);
        doReturn("new-address@example.com").when(changed).getEmail();
        when(users.findById(invitee.getId())).thenReturn(Optional.of(changed));

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.decline(invitee.getId(), invitation.getId()));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertNothingWritten();
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    @Test
    void decliningAnExpiredInvitationMarksItExpiredCommitsAndThenReportsGone() {
        OrganizationInvitation invitation = memberInvitation();
        clock.set(invitation.getExpiresAt());

        assertThrows(InvitationExpiredException.class, () -> service.decline(invitee.getId(), invitation.getId()));

        assertEquals(InvitationStatus.EXPIRED, invitation.getStatus());
        List<AuditEvent> trail = savedAudits(1);
        assertEquals(AuditAction.INVITATION_EXPIRED, trail.get(0).getAction());
        assertNull(trail.get(0).getActorUserId());
        assertCommittedAfterTimeWasRead();
    }

    @Test
    void decliningAnInvitationAlreadyMarkedExpiredIsGoneWithoutWrites() {
        OrganizationInvitation invitation = memberInvitation();
        clock.set(invitation.getExpiresAt().plusSeconds(1));
        invitation.markExpired(clock.instant());

        assertThrows(InvitationExpiredException.class, () -> service.decline(invitee.getId(), invitation.getId()));

        assertNothingWritten();
    }

    @Test
    void aClosedInvitationCannotBeDeclinedAgainOrAfterAcceptOrCancel() {
        OrganizationInvitation declined = memberInvitation();
        declined.decline(T0.plusSeconds(1));
        OrganizationInvitation accepted = memberInvitation();
        accepted.accept(T0.plusSeconds(1), new OrganizationMembership(
                invitee, org, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE));
        OrganizationInvitation cancelled = memberInvitation();
        cancelled.cancel(T0.plusSeconds(1), admin);
        OrganizationInvitation systemCancelled = memberInvitation();
        systemCancelled.cancelBySystem(T0.plusSeconds(1));

        for (OrganizationInvitation closed : List.of(declined, accepted, cancelled, systemCancelled)) {
            InvitationStatus before = closed.getStatus();
            assertThrows(InvitationNotPendingException.class, () -> service.decline(invitee.getId(), closed.getId()));
            assertEquals(before, closed.getStatus());
        }
        assertNothingWritten();
    }
}
