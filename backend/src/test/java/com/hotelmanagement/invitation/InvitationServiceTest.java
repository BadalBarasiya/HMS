package com.hotelmanagement.invitation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
 * Rules of InvitationService with mocked repositories, a fake mail sender and a movable clock. Real row locks and
 * concurrency are covered against PostgreSQL by InvitationServiceIntegrationTest and
 * InvitationServiceLockWaitIntegrationTest; here the ORDER of lock, time read, commit and email is recorded.
 */
class InvitationServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-23T12:00:00Z");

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

        owner = member("Olivia Owner", "owner@example.com", OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        admin = member("Adam Admin", "admin@example.com", OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        invitee = verifiedUser("Ivy Invitee", "ivy@example.com");
    }

    // ---- fixtures ----

    private static User verifiedUser(String name, String email) {
        User user = new User(name, email, "placeholder");
        user.markEmailVerified(T0.minus(Duration.ofDays(1)));
        return user;
    }

    private User member(String name, String email, OrganizationRole role, MembershipStatus status) {
        User user = verifiedUser(name, email);
        register(user);
        when(memberships.findByUserIdAndOrganizationId(user.getId(), orgId))
                .thenReturn(Optional.of(new OrganizationMembership(user, org, role, status)));
        return user;
    }

    /** Makes the user findable by id and by email. Memberships are stubbed separately. */
    private void register(User user) {
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
    }

    private void membershipOf(User user, OrganizationRole role, MembershipStatus status) {
        when(memberships.findByUserIdAndOrganizationId(user.getId(), orgId))
                .thenReturn(Optional.of(new OrganizationMembership(user, org, role, status)));
    }

    private void invitableInvitee() {
        register(invitee);
    }

    /** A stored invitation, findable (and lockable) in this organization. */
    private OrganizationInvitation existing(User inviter, OrganizationRole role, Instant sentAt) {
        OrganizationInvitation invitation = OrganizationInvitation.create(org, invitee, role, inviter, sentAt);
        when(invitations.findByIdAndOrganizationIdForUpdate(invitation.getId(), orgId)).thenAnswer(call -> {
            events.add("invitation-lock");
            return Optional.of(invitation);
        });
        when(invitations.findByIdAndOrganizationId(invitation.getId(), orgId)).thenReturn(Optional.of(invitation));
        return invitation;
    }

    private static ResponseStatusException status(Throwable thrown) {
        return assertInstanceOf(ResponseStatusException.class, thrown);
    }

    private List<AuditEvent> savedAudits(int expected) {
        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits, times(expected)).save(captor.capture());
        return captor.getAllValues();
    }

    private void assertNothingChanged() {
        verify(invitations, never()).saveAndFlush(any());
        verify(audits, never()).save(any());
        assertTrue(sender.sent().isEmpty());
    }

    // =========================================================================================== create

    @Test
    void anOwnerCreatesAnInvitationAndTheInviteeIsNotified() {
        invitableInvitee();

        InvitationOutcome outcome = service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_ADMIN);

        assertTrue(outcome.notificationSent());
        InvitationView view = outcome.invitation();
        assertEquals(InvitationStatus.PENDING, view.status());
        assertEquals(OrganizationRole.ORGANIZATION_ADMIN, view.role());
        assertEquals(orgId, view.organizationId());
        assertEquals(invitee.getId(), view.invitedUserId());
        assertEquals(owner.getId(), view.invitedBy().id());
        assertEquals(1, view.sendCount());
        assertEquals(T0, view.createdAt());
        assertEquals(T0.plus(Duration.ofDays(7)), view.expiresAt());
        assertFalse(view.cancelledBySystem());

        assertEquals(1, sender.sent().size());
        assertEquals("ivy@example.com", sender.last().to());
        assertTrue(sender.last().textBody().contains("Acme Hotels"));
        assertTrue(sender.last().textBody().contains("https://app.example.test/invitations"));
        assertFalse(sender.last().textBody().toLowerCase().contains("token"));
    }

    @Test
    void theInviteeEmailIsTrimmedAndLowercased() {
        invitableInvitee();

        InvitationOutcome outcome = service.create(owner.getId(), orgId, "  IVY@Example.COM ", OrganizationRole.ORGANIZATION_MEMBER);

        assertEquals("ivy@example.com", outcome.invitation().invitedEmail());
    }

    @Test
    void anAdminMayInviteAPlainMember() {
        invitableInvitee();

        InvitationOutcome outcome = service.create(admin.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER);

        assertEquals(OrganizationRole.ORGANIZATION_MEMBER, outcome.invitation().role());
        assertEquals(admin.getId(), outcome.invitation().invitedBy().id());
    }

    @Test
    void anAdminMayNotInviteAnAdminOrAnOwner() {
        invitableInvitee();

        for (OrganizationRole role : List.of(OrganizationRole.ORGANIZATION_ADMIN, OrganizationRole.ORGANIZATION_OWNER)) {
            ResponseStatusException refused = status(assertThrows(ResponseStatusException.class,
                    () -> service.create(admin.getId(), orgId, "ivy@example.com", role)));
            assertEquals(HttpStatus.FORBIDDEN, refused.getStatusCode());
        }
        assertNothingChanged();
    }

    @Test
    void aPlainMemberCannotInvite() {
        User plain = member("Pam Plain", "pam@example.com", OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        invitableInvitee();

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.create(plain.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));

        assertEquals(HttpStatus.FORBIDDEN, refused.getStatusCode());
        assertNothingChanged();
    }

    @Test
    void someoneWithoutAnActiveMembershipGetsNotFoundAndNeverCausesALock() {
        User stranger = verifiedUser("Sam Stranger", "sam@example.com");
        register(stranger);
        User inactive = member("Ina Inactive", "ina@example.com", OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.INACTIVE);
        User suspended = member("Sue Suspended", "sue@example.com", OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.SUSPENDED);
        invitableInvitee();

        for (User actor : List.of(stranger, inactive, suspended)) {
            ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                    () -> service.create(actor.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));
            assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        }
        verify(organizations, never()).findByIdForUpdate(any());
        assertNothingChanged();
    }

    @Test
    void aFrontendSuppliedOrganizationThatDoesNotExistIsNotFound() {
        UUID other = UUID.randomUUID();
        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.create(owner.getId(), other, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));
        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertNothingChanged();
    }

    @Test
    void anUnverifiedActorCannotInvite() {
        User unverified = new User("Una Unverified", "una@example.com", "placeholder");
        register(unverified);
        membershipOf(unverified, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        invitableInvitee();

        assertThrows(EmailNotVerifiedException.class,
                () -> service.create(unverified.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));

        assertNothingChanged();
    }

    @Test
    void aDeactivatedActorAccountCannotInvite() {
        User deactivated = spy(verifiedUser("Dee Deactivated", "dee@example.com"));
        doReturn(false).when(deactivated).isActive();
        register(deactivated);
        membershipOf(deactivated, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        invitableInvitee();

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.create(deactivated.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertNothingChanged();
    }

    @Test
    void unknownDeactivatedAndUnverifiedInviteesAllGetTheSameAnswer() {
        User unverifiedInvitee = new User("Uma", "uma@example.com", "placeholder");
        register(unverifiedInvitee);
        User deactivatedInvitee = spy(verifiedUser("Dan", "dan@example.com"));
        doReturn(false).when(deactivatedInvitee).isActive();
        register(deactivatedInvitee);

        List<String> messages = new ArrayList<>();
        for (String email : List.of("nobody@example.com", "uma@example.com", "dan@example.com")) {
            ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                    () -> service.create(owner.getId(), orgId, email, OrganizationRole.ORGANIZATION_MEMBER));
            assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
            messages.add(refused.getReason());
        }
        assertEquals(1, messages.stream().distinct().count());
        assertNothingChanged();
    }

    @Test
    void invitingYourselfIsRefusedBecauseYouAreAlreadyAMember() {
        assertThrows(AlreadyMemberException.class,
                () -> service.create(owner.getId(), orgId, "owner@example.com", OrganizationRole.ORGANIZATION_MEMBER));
        assertNothingChanged();
    }

    @Test
    void activeSuspendedAndLegacyInvitedMembersCannotBeInvited() {
        invitableInvitee();
        for (MembershipStatus blocking : List.of(MembershipStatus.ACTIVE, MembershipStatus.SUSPENDED, MembershipStatus.INVITED)) {
            membershipOf(invitee, OrganizationRole.ORGANIZATION_MEMBER, blocking);
            assertThrows(AlreadyMemberException.class,
                    () -> service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER),
                    "status " + blocking);
        }
        assertNothingChanged();
    }

    @Test
    void anInactiveMemberCanBeInvitedAgain() {
        invitableInvitee();
        membershipOf(invitee, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE);

        InvitationOutcome outcome = service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_ADMIN);

        assertEquals(InvitationStatus.PENDING, outcome.invitation().status());
    }

    @Test
    void anAdminCannotUseAnInvitationToTouchAnInactiveAdminOrOwner() {
        invitableInvitee();
        for (OrganizationRole inactiveRole : List.of(OrganizationRole.ORGANIZATION_ADMIN, OrganizationRole.ORGANIZATION_OWNER)) {
            membershipOf(invitee, inactiveRole, MembershipStatus.INACTIVE);
            ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                    () -> service.create(admin.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));
            assertEquals(HttpStatus.FORBIDDEN, refused.getStatusCode());
        }
        assertNothingChanged();
    }

    @Test
    void aSecondLiveInvitationForTheSameUserIsRefused() {
        invitableInvitee();
        OrganizationInvitation live = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofDays(1)));
        when(invitations.findByOrganizationIdAndInvitedUserIdAndStatus(orgId, invitee.getId(), InvitationStatus.PENDING))
                .thenReturn(Optional.of(live));

        assertThrows(InvitationAlreadyPendingException.class,
                () -> service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));

        assertNothingChanged();
    }

    @Test
    void anExpiredButStillPendingInvitationIsClosedByTheSystemAndANewOneIsCreated() {
        invitableInvitee();
        OrganizationInvitation stale = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofDays(8)));
        when(invitations.findByOrganizationIdAndInvitedUserIdAndStatus(orgId, invitee.getId(), InvitationStatus.PENDING))
                .thenReturn(Optional.of(stale));

        InvitationOutcome outcome = service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER);

        assertEquals(InvitationStatus.EXPIRED, stale.getStatus());
        assertEquals(InvitationStatus.PENDING, outcome.invitation().status());
        List<AuditEvent> written = savedAudits(2);
        assertEquals(AuditAction.INVITATION_EXPIRED, written.get(0).getAction());
        assertNull(written.get(0).getActorUserId(), "expiry is the system's doing; no user is invented");
        assertEquals(stale.getId(), written.get(0).getSubjectId());
        assertEquals(AuditAction.INVITATION_CREATED, written.get(1).getAction());
    }

    @Test
    void aRecentDeclineBlocksANewInvitationUntilTheCooldownEnds() {
        invitableInvitee();
        OrganizationInvitation declined = OrganizationInvitation.create(org, invitee, OrganizationRole.ORGANIZATION_MEMBER,
                owner, T0.minus(Duration.ofHours(2)));
        declined.decline(T0.minus(Duration.ofMinutes(30)));
        when(invitations.findLatestDeclined(orgId, invitee.getId())).thenReturn(Optional.of(declined));

        DeclineCooldownException refused = assertThrows(DeclineCooldownException.class,
                () -> service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));

        assertEquals(Duration.ofMinutes(30), refused.getRetryAfter());
        assertNothingChanged();
    }

    @Test
    void theCooldownIsOverExactlyOneHourAfterTheDecline() {
        invitableInvitee();
        OrganizationInvitation declined = OrganizationInvitation.create(org, invitee, OrganizationRole.ORGANIZATION_MEMBER,
                owner, T0.minus(Duration.ofHours(2)));
        declined.decline(T0.minus(Duration.ofHours(1)));
        when(invitations.findLatestDeclined(orgId, invitee.getId())).thenReturn(Optional.of(declined));

        InvitationOutcome outcome = service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER);

        assertEquals(InvitationStatus.PENDING, outcome.invitation().status());
    }

    @Test
    void theFiftyFirstLiveInvitationIsRefusedButTheFiftiethIsAllowed() {
        invitableInvitee();
        when(invitations.countLive(eq(orgId), any())).thenReturn(49L);
        assertEquals(InvitationStatus.PENDING,
                service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER).invitation().status());

        when(invitations.countLive(eq(orgId), any())).thenReturn(50L);
        sender.clear();
        assertThrows(InvitationLimitReachedException.class,
                () -> service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void aFailedEmailKeepsTheInvitationAndReportsNotificationSentFalse() {
        invitableInvitee();
        sender.failFromNowOn(true);

        InvitationOutcome outcome = service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER);

        assertFalse(outcome.notificationSent());
        assertEquals(InvitationStatus.PENDING, outcome.invitation().status());
        verify(invitations).saveAndFlush(any(OrganizationInvitation.class));
        assertEquals(AuditAction.INVITATION_CREATED, savedAudits(1).get(0).getAction());
    }

    @Test
    void anUnexpectedMailFailureIsAlsoBestEffort() {
        invitableInvitee();
        sender.beforeSend(message -> { throw new IllegalStateException("boom"); });

        InvitationOutcome outcome = service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER);

        assertFalse(outcome.notificationSent());
    }

    @Test
    void theEmailGoesOutOnlyAfterTheInvitationIsCommitted() {
        invitableInvitee();

        service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER);

        int email = events.indexOf("email");
        assertTrue(events.lastIndexOf("commit") < email, "email must come after the last commit: " + events);
        assertEquals(events.size() - 1, email, "nothing happens after the email: " + events);
    }

    @Test
    void theOrganizationIsLockedBeforeTimeIsReadAndAfterTheCheapRefusal() {
        invitableInvitee();

        service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER);

        assertTrue(events.indexOf("org-lock") >= 0);
        assertTrue(events.indexOf("org-lock") < events.indexOf("now"), events.toString());
        assertEquals(1, events.stream().filter("org-lock"::equals).count());
    }

    @Test
    void auditDetailsNeverContainAnEmailAddressOrToken() {
        invitableInvitee();

        service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_ADMIN);

        AuditEvent event = savedAudits(1).get(0);
        assertEquals(AuditSubjectType.INVITATION, event.getSubjectType());
        assertEquals(owner.getId(), event.getActorUserId());
        assertEquals(orgId, event.getOrganizationId());
        assertEquals("ORGANIZATION_ADMIN", event.getDetails().get("role"));
        for (var entry : event.getDetails().entrySet()) {
            assertFalse(entry.getKey().toLowerCase().contains("email"));
            assertFalse(String.valueOf(entry.getValue()).contains("@"));
        }
    }

    @Test
    void aRaceThatReachesTheUniqueIndexIsReportedAsAlreadyPending() {
        invitableInvitee();
        when(invitations.saveAndFlush(any(OrganizationInvitation.class))).thenThrow(new DataIntegrityViolationException("x",
                new RuntimeException("duplicate key value violates unique constraint \"organization_invitations_one_pending_idx\"")));

        assertThrows(InvitationAlreadyPendingException.class,
                () -> service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void anyOtherIntegrityViolationIsNotDisguised() {
        invitableInvitee();
        when(invitations.saveAndFlush(any(OrganizationInvitation.class))).thenThrow(new DataIntegrityViolationException("x",
                new RuntimeException("violates check constraint \"something_else\"")));

        assertThrows(DataIntegrityViolationException.class,
                () -> service.create(owner.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER));
    }

    // =========================================================================================== resend

    @Test
    void anOwnerResendsAfterTheIntervalAndGetsAFreshExpiry() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));
        invitableInvitee();

        InvitationOutcome outcome = service.resend(owner.getId(), orgId, invitation.getId());

        assertTrue(outcome.notificationSent());
        assertEquals(2, outcome.invitation().sendCount());
        assertEquals(T0, outcome.invitation().lastSentAt());
        assertEquals(T0.plus(Duration.ofDays(7)), outcome.invitation().expiresAt());
        assertEquals(1, sender.sent().size());
        AuditEvent audit = savedAudits(1).get(0);
        assertEquals(AuditAction.INVITATION_RESENT, audit.getAction());
        assertEquals(owner.getId(), audit.getActorUserId());
        assertEquals(2, ((Number) audit.getDetails().get("sendCount")).intValue());
    }

    @Test
    void resendingWithinTheHourIsRefusedWithTheRemainingWait() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofMinutes(20)));
        invitableInvitee();

        InvitationResendTooSoonException refused = assertThrows(InvitationResendTooSoonException.class,
                () -> service.resend(owner.getId(), orgId, invitation.getId()));

        assertEquals(Duration.ofMinutes(40), refused.getRetryAfter());
        assertEquals(1, invitation.getSendCount());
        assertNothingChanged();
    }

    @Test
    void resendingExactlyOneHourAfterTheLastSendIsAllowed() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(1)));
        invitableInvitee();

        assertEquals(2, service.resend(owner.getId(), orgId, invitation.getId()).invitation().sendCount());
    }

    @Test
    void aFailedEmailOnResendStillKeepsTheResend() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(3)));
        invitableInvitee();
        sender.failFromNowOn(true);

        InvitationOutcome outcome = service.resend(owner.getId(), orgId, invitation.getId());

        assertFalse(outcome.notificationSent());
        assertEquals(2, invitation.getSendCount());
        verify(audits).save(any(AuditEvent.class));
    }

    @Test
    void onlyAPendingInvitationCanBeResent() {
        invitableInvitee();
        OrganizationInvitation cancelled = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(3)));
        cancelled.cancel(T0.minus(Duration.ofHours(2)), owner);
        OrganizationInvitation declined = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(3)));
        declined.decline(T0.minus(Duration.ofHours(2)));

        for (OrganizationInvitation closed : List.of(cancelled, declined)) {
            assertThrows(InvitationNotPendingException.class, () -> service.resend(owner.getId(), orgId, closed.getId()));
        }
        assertNothingChanged();
    }

    @Test
    void anExpiredButStillPendingInvitationCanBeRevivedWhenThereIsRoom() {
        OrganizationInvitation stale = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofDays(9)));
        invitableInvitee();
        when(invitations.countLive(eq(orgId), any())).thenReturn(49L);

        InvitationOutcome outcome = service.resend(owner.getId(), orgId, stale.getId());

        assertEquals(InvitationStatus.PENDING, outcome.invitation().status());
        assertEquals(T0.plus(Duration.ofDays(7)), outcome.invitation().expiresAt());
    }

    @Test
    void revivingAnExpiredInvitationIsRefusedWhenTheOrganizationIsFull() {
        OrganizationInvitation stale = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofDays(9)));
        invitableInvitee();
        when(invitations.countLive(eq(orgId), any())).thenReturn(50L);

        assertThrows(InvitationLimitReachedException.class, () -> service.resend(owner.getId(), orgId, stale.getId()));

        assertEquals(1, stale.getSendCount());
        assertNothingChanged();
    }

    @Test
    void resendingALiveInvitationNeedsNoRoomBecauseItAlreadyCounts() {
        OrganizationInvitation live = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));
        invitableInvitee();
        when(invitations.countLive(eq(orgId), any())).thenReturn(50L);

        assertEquals(2, service.resend(owner.getId(), orgId, live.getId()).invitation().sendCount());
    }

    @Test
    void anAdminCanResendMemberInvitationsButNotAdminOnes() {
        invitableInvitee();
        OrganizationInvitation forMember = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));
        OrganizationInvitation forAdmin = existing(owner, OrganizationRole.ORGANIZATION_ADMIN, T0.minus(Duration.ofHours(2)));

        assertEquals(2, service.resend(admin.getId(), orgId, forMember.getId()).invitation().sendCount());
        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.resend(admin.getId(), orgId, forAdmin.getId()));
        assertEquals(HttpStatus.FORBIDDEN, refused.getStatusCode());
        assertEquals(1, forAdmin.getSendCount());
    }

    @Test
    void anInvitationOfAnotherOrganizationIsNotFoundWhateverTheIdIs() {
        invitableInvitee();
        UUID foreign = UUID.randomUUID();      // not stubbed: the organization-scoped finder returns nothing

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.resend(owner.getId(), orgId, foreign));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        verify(invitations, never()).findByIdForUpdate(any());
        assertNothingChanged();
    }

    @Test
    void resendIsRefusedWhenTheInviteeHasMeanwhileBecomeAMember() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));
        invitableInvitee();
        membershipOf(invitee, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);

        assertThrows(AlreadyMemberException.class, () -> service.resend(owner.getId(), orgId, invitation.getId()));
        assertNothingChanged();
    }

    @Test
    void resendIsRefusedWhenTheInviteeAccountWasDeactivated() {
        User gone = spy(verifiedUser("Gina Gone", "gina@example.com"));
        doReturn(false).when(gone).isActive();
        OrganizationInvitation invitation = OrganizationInvitation.create(org, gone, OrganizationRole.ORGANIZATION_MEMBER,
                owner, T0.minus(Duration.ofHours(2)));
        when(invitations.findByIdAndOrganizationIdForUpdate(invitation.getId(), orgId)).thenReturn(Optional.of(invitation));

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.resend(owner.getId(), orgId, invitation.getId()));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertNothingChanged();
    }

    @Test
    void anUnverifiedActorCannotResendAndAPlainMemberOrStrangerIsRefusedWithoutLocks() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));
        invitableInvitee();
        User unverified = new User("Una", "una@example.com", "placeholder");
        register(unverified);
        membershipOf(unverified, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        assertThrows(EmailNotVerifiedException.class, () -> service.resend(unverified.getId(), orgId, invitation.getId()));

        User plain = member("Pam", "pam@example.com", OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.resend(plain.getId(), orgId, invitation.getId())).getStatusCode());

        User stranger = verifiedUser("Sam", "sam@example.com");
        register(stranger);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.resend(stranger.getId(), orgId, invitation.getId())).getStatusCode());

        assertNothingChanged();
        assertEquals(1, invitation.getSendCount());
    }

    @Test
    void resendLocksTheOrganizationThenTheInvitationThenReadsTime() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));
        invitableInvitee();

        service.resend(owner.getId(), orgId, invitation.getId());

        int org = events.indexOf("org-lock");
        int inv = events.indexOf("invitation-lock");
        int now = events.indexOf("now");
        assertTrue(org >= 0 && org < inv && inv < now, events.toString());
    }

    // =========================================================================================== cancel

    @Test
    void anOwnerCancelsAndIsRecordedAsTheCanceller() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_ADMIN, T0.minus(Duration.ofHours(2)));

        InvitationView view = service.cancel(owner.getId(), orgId, invitation.getId());

        assertEquals(InvitationStatus.CANCELLED, view.status());
        assertEquals(T0, view.closedAt());
        assertEquals(owner.getId(), view.cancelledBy().id());
        assertFalse(view.cancelledBySystem());
        assertEquals(owner.getId(), invitation.getCancelledBy().getId());
        AuditEvent audit = savedAudits(1).get(0);
        assertEquals(AuditAction.INVITATION_CANCELLED, audit.getAction());
        assertEquals(owner.getId(), audit.getActorUserId());
        assertEquals("USER", audit.getDetails().get("initiator"));
        assertTrue(sender.sent().isEmpty(), "cancelling sends no email");
    }

    @Test
    void anInvitationPastItsExpiryButStillPendingCanBeCancelled() {
        OrganizationInvitation stale = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofDays(9)));

        assertEquals(InvitationStatus.CANCELLED, service.cancel(owner.getId(), orgId, stale.getId()).status());
    }

    @Test
    void onlyAPendingInvitationCanBeCancelled() {
        OrganizationInvitation cancelled = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(3)));
        cancelled.cancel(T0.minus(Duration.ofHours(2)), owner);
        OrganizationInvitation declined = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(3)));
        declined.decline(T0.minus(Duration.ofHours(2)));

        for (OrganizationInvitation closed : List.of(cancelled, declined)) {
            assertThrows(InvitationNotPendingException.class, () -> service.cancel(owner.getId(), orgId, closed.getId()));
        }
        verify(audits, never()).save(any());
    }

    @Test
    void anAdminCancelsMemberInvitationsButNotAdminOnes() {
        OrganizationInvitation forMember = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));
        OrganizationInvitation forAdmin = existing(owner, OrganizationRole.ORGANIZATION_ADMIN, T0.minus(Duration.ofHours(2)));

        assertEquals(InvitationStatus.CANCELLED, service.cancel(admin.getId(), orgId, forMember.getId()).status());
        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.cancel(admin.getId(), orgId, forAdmin.getId()));
        assertEquals(HttpStatus.FORBIDDEN, refused.getStatusCode());
        assertEquals(InvitationStatus.PENDING, forAdmin.getStatus());
    }

    @Test
    void cancelRefusesPlainMembersStrangersUnverifiedActorsAndForeignInvitations() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));
        User plain = member("Pam", "pam@example.com", OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        User stranger = verifiedUser("Sam", "sam@example.com");
        register(stranger);
        User unverified = new User("Una", "una@example.com", "placeholder");
        register(unverified);
        membershipOf(unverified, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.cancel(plain.getId(), orgId, invitation.getId())).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.cancel(stranger.getId(), orgId, invitation.getId())).getStatusCode());
        assertThrows(EmailNotVerifiedException.class, () -> service.cancel(unverified.getId(), orgId, invitation.getId()));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.cancel(owner.getId(), orgId, UUID.randomUUID())).getStatusCode());

        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        verify(audits, never()).save(any());
    }

    @Test
    void cancelLocksTheOrganizationThenTheInvitationThenReadsTime() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));

        service.cancel(owner.getId(), orgId, invitation.getId());

        int org = events.indexOf("org-lock");
        int inv = events.indexOf("invitation-lock");
        int now = events.indexOf("now");
        assertTrue(org >= 0 && org < inv && inv < now, events.toString());
    }

    // =========================================================================================== reads

    @Test
    void ownersAndAdminsListInvitationsWithTheirEffectiveStatus() {
        OrganizationInvitation live = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));
        OrganizationInvitation stale = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofDays(9)));
        when(invitations.findByOrganizationIdOrderByCreatedAtDesc(orgId)).thenReturn(List.of(live, stale));

        for (User actor : List.of(owner, admin)) {
            List<InvitationView> all = service.list(actor.getId(), orgId, null);
            assertEquals(List.of(InvitationStatus.PENDING, InvitationStatus.EXPIRED),
                    all.stream().map(InvitationView::status).toList());
            assertEquals(List.of(stale.getId()), service.list(actor.getId(), orgId, InvitationStatus.EXPIRED)
                    .stream().map(InvitationView::id).toList());
            assertEquals(List.of(live.getId()), service.list(actor.getId(), orgId, InvitationStatus.PENDING)
                    .stream().map(InvitationView::id).toList());
        }
        verify(organizations, never()).findByIdForUpdate(any());
    }

    @Test
    void listAndGetRefuseMembersAndStrangers() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofHours(2)));
        User plain = member("Pam", "pam@example.com", OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        User stranger = verifiedUser("Sam", "sam@example.com");
        register(stranger);

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.list(plain.getId(), orgId, null)).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.get(plain.getId(), orgId, invitation.getId())).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.list(stranger.getId(), orgId, null)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.get(stranger.getId(), orgId, invitation.getId())).getStatusCode());
    }

    @Test
    void getShowsOneInvitationAndNeverOneFromAnotherOrganization() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_MEMBER, T0.minus(Duration.ofDays(9)));

        InvitationView view = service.get(admin.getId(), orgId, invitation.getId());
        assertEquals(invitation.getId(), view.id());
        assertEquals(InvitationStatus.EXPIRED, view.status(), "past its expiry it is shown as expired");

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.get(owner.getId(), orgId, UUID.randomUUID())).getStatusCode());
        verify(organizations, never()).findByIdForUpdate(any());
    }

    @Test
    void theInvitedUserSeesOnlyWhatTheyNeedToDecide() {
        OrganizationInvitation invitation = existing(owner, OrganizationRole.ORGANIZATION_ADMIN, T0.minus(Duration.ofHours(2)));
        when(invitations.findLiveForInvitedUser(eq(invitee.getId()), any())).thenReturn(List.of(invitation));

        List<ReceivedInvitationView> mine = service.listReceived(invitee.getId());

        assertEquals(1, mine.size());
        ReceivedInvitationView view = mine.get(0);
        assertEquals(invitation.getId(), view.id());
        assertEquals(orgId, view.organizationId());
        assertEquals("Acme Hotels", view.organizationName());
        assertEquals(OrganizationRole.ORGANIZATION_ADMIN, view.role());
        assertEquals("Olivia Owner", view.invitedByName());
        assertEquals(invitation.getExpiresAt(), view.expiresAt());
        for (var component : ReceivedInvitationView.class.getRecordComponents()) {
            assertFalse(component.getName().toLowerCase().contains("email"), component.getName());
        }
    }

    @Test
    void theReceivedListIsScopedToTheCallerAndIsEmptyWhenThereIsNothing() {
        assertTrue(service.listReceived(UUID.randomUUID()).isEmpty());
        UUID caller = invitee.getId();
        service.listReceived(caller);
        verify(invitations).findLiveForInvitedUser(eq(caller), any());
    }
}
