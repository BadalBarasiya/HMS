package com.hotelmanagement.invitation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditEventRepository;
import com.hotelmanagement.audit.AuditSubjectType;
import com.hotelmanagement.organization.MembershipStatus;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationMembership;
import com.hotelmanagement.organization.OrganizationMembershipRepository;
import com.hotelmanagement.organization.OrganizationRepository;
import com.hotelmanagement.organization.OrganizationRole;
import com.hotelmanagement.testsupport.FakeEmailSender;
import com.hotelmanagement.testsupport.RequireTestDatabase;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * InvitationService with the real repositories and PostgreSQL, and a fake mail sender. Guarded to
 * hotel_management_test and rolled back after every test.
 *
 * <p>A refused request throws inside the service's own transaction, which here joins the test's transaction.
 * To stay independent of how that is marked, a test keeps its refusal as its last step wherever it can, and a
 * flow that needs "refused, then allowed" is split into two tests.
 *
 * <p>Time is the database's wall clock, as in production. Tests move time by shifting stored timestamps back
 * in SQL, never by waiting. Races are covered by InvitationServiceLockWaitIntegrationTest.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest
@Import(InvitationServiceIntegrationTest.TestBeans.class)
@Transactional
class InvitationServiceIntegrationTest {

    @TestConfiguration
    static class TestBeans {
        @Bean @Primary FakeEmailSender fakeEmailSender() { return new FakeEmailSender(); }
    }

    @Autowired InvitationService service;
    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired OrganizationMembershipRepository memberships;
    @Autowired OrganizationInvitationRepository invitations;
    @Autowired AuditEventRepository audits;
    @Autowired FakeEmailSender sender;
    @Autowired JdbcTemplate jdbc;
    @PersistenceContext EntityManager entityManager;

    private Organization org;
    private User owner;
    private User admin;
    private User invitee;

    @BeforeEach
    void fixtures() {
        sender.clear();
        org = organizations.saveAndFlush(new Organization("Invitation Test Org " + UUID.randomUUID()));
        owner = verifiedUser("Olivia Owner");
        admin = verifiedUser("Adam Admin");
        invitee = verifiedUser("Ivy Invitee");
        join(owner, org, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        join(admin, org, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
    }

    // ---- helpers ----

    private User verifiedUser(String name) {
        User user = users.saveAndFlush(new User(name, UUID.randomUUID() + "@example.com", "test-placeholder"));
        user.markEmailVerified(Instant.now());
        return users.saveAndFlush(user);
    }

    private OrganizationMembership join(User user, Organization organization, OrganizationRole role, MembershipStatus status) {
        return memberships.saveAndFlush(new OrganizationMembership(user, organization, role, status));
    }

    private InvitationOutcome invite(User actor, User target, OrganizationRole role) {
        return service.create(actor.getId(), org.getId(), target.getEmail(), role);
    }

    private OrganizationInvitation stored(InvitationOutcome outcome) {
        entityManager.flush();
        entityManager.clear();
        return invitations.findById(outcome.invitation().id()).orElseThrow();
    }

    private OrganizationInvitation storedFor(User target) {
        entityManager.flush();
        entityManager.clear();
        return invitations.findByOrganizationIdAndInvitedUserIdAndStatus(org.getId(), target.getId(), InvitationStatus.PENDING)
                .orElseThrow();
    }

    /** Makes an invitation look {@code elapsed} older: every one of its timestamps moves back together. */
    private void age(UUID invitationId, Duration elapsed) {
        entityManager.flush();
        double seconds = elapsed.toMillis() / 1000.0;
        jdbc.update("update organization_invitations set created_at = created_at - make_interval(secs => ?), "
                + "last_sent_at = last_sent_at - make_interval(secs => ?), "
                + "expires_at = expires_at - make_interval(secs => ?), "
                + "closed_at = closed_at - make_interval(secs => ?), "
                + "updated_at = updated_at - make_interval(secs => ?) where id = ?",
                seconds, seconds, seconds, seconds, seconds, invitationId);
        entityManager.clear();
    }

    private int count(String sql, Object... args) {
        entityManager.flush();
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private void fillWithLiveInvitations(int howMany) {
        Instant now = Instant.now();
        for (int i = 0; i < howMany; i++) {
            invitations.save(OrganizationInvitation.create(
                    org, verifiedUser("Filler " + i), OrganizationRole.ORGANIZATION_MEMBER, owner, now));
        }
        invitations.flush();
    }

    // ---- create ----

    @Test
    void createStoresTheInvitationAuditsItAndNotifiesTheInvitee() {
        Instant before = Instant.now().minusSeconds(5);

        InvitationOutcome outcome = invite(owner, invitee, OrganizationRole.ORGANIZATION_ADMIN);

        assertTrue(outcome.notificationSent());
        OrganizationInvitation stored = storedFor(invitee);
        assertEquals(outcome.invitation().id(), stored.getId());
        assertEquals(OrganizationRole.ORGANIZATION_ADMIN, stored.getRole());
        assertEquals(owner.getId(), stored.getInvitedBy().getId());
        assertEquals(invitee.getEmail(), stored.getInvitedEmail());
        assertEquals(1, stored.getSendCount());
        assertTrue(stored.getCreatedAt().isAfter(before));
        assertEquals(Duration.ofDays(7), Duration.between(stored.getLastSentAt(), stored.getExpiresAt()));
        assertEquals(0, count("select count(*) from organization_memberships where user_id = ? and organization_id = ?",
                invitee.getId(), org.getId()), "an invitation creates no membership");

        List<AuditEvent> trail = audits.findBySubjectTypeAndSubjectIdOrderByOccurredAtAsc(AuditSubjectType.INVITATION, stored.getId());
        assertEquals(1, trail.size());
        assertEquals(AuditAction.INVITATION_CREATED, trail.get(0).getAction());
        assertEquals(owner.getId(), trail.get(0).getActorUserId());
        assertEquals(org.getId(), trail.get(0).getOrganizationId());
        String details = jdbc.queryForObject("select details::text from audit_events where subject_id = ?", String.class, stored.getId());
        assertFalse(details.contains("@"));
        assertFalse(details.contains(invitee.getEmail()));

        assertEquals(1, sender.sent().size());
        assertEquals(invitee.getEmail(), sender.last().to());
    }

    @Test
    void anAdminCanInviteAPlainMember() {
        assertEquals(OrganizationRole.ORGANIZATION_MEMBER, invite(admin, invitee, OrganizationRole.ORGANIZATION_MEMBER).invitation().role());
    }

    @Test
    void anAdminInvitingAnAdminIsRefusedAndNothingIsStored() {
        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> invite(admin, invitee, OrganizationRole.ORGANIZATION_ADMIN));

        assertEquals(HttpStatus.FORBIDDEN, refused.getStatusCode());
        assertEquals(0, count("select count(*) from organization_invitations where invited_user_id = ?", invitee.getId()));
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void aFailedEmailLeavesTheInvitationInPlace() {
        sender.failFromNowOn(true);

        InvitationOutcome outcome = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);

        assertFalse(outcome.notificationSent());
        assertEquals(InvitationStatus.PENDING, storedFor(invitee).getStatus());
        assertEquals(1, count("select count(*) from audit_events where subject_id = ? and action = 'INVITATION_CREATED'",
                outcome.invitation().id()));
    }

    @Test
    void aSecondLiveInvitationIsRefusedAndTheFirstIsUntouched() {
        InvitationOutcome first = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);

        assertThrows(InvitationAlreadyPendingException.class, () -> invite(admin, invitee, OrganizationRole.ORGANIZATION_MEMBER));

        assertEquals(1, count("select count(*) from organization_invitations where invited_user_id = ?", invitee.getId()));
        assertEquals(first.invitation().id(), storedFor(invitee).getId());
    }

    @Test
    void anExpiredPendingInvitationIsClosedByTheSystemAndReplaced() {
        OrganizationInvitation old = stored(invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));
        age(old.getId(), Duration.ofDays(8));
        sender.clear();

        InvitationOutcome fresh = invite(owner, invitee, OrganizationRole.ORGANIZATION_ADMIN);

        assertTrue(!old.getId().equals(fresh.invitation().id()));
        entityManager.flush();
        entityManager.clear();
        assertEquals(InvitationStatus.EXPIRED, invitations.findById(old.getId()).orElseThrow().getStatus());
        assertEquals(InvitationStatus.PENDING, invitations.findById(fresh.invitation().id()).orElseThrow().getStatus());
        List<AuditEvent> trail = audits.findBySubjectTypeAndSubjectIdOrderByOccurredAtAsc(AuditSubjectType.INVITATION, old.getId());
        AuditEvent expired = trail.get(trail.size() - 1);
        assertEquals(AuditAction.INVITATION_EXPIRED, expired.getAction());
        assertNull(expired.getActorUserId());
    }

    @Test
    void aDeclineLessThanAnHourAgoBlocksANewInvitation() {
        OrganizationInvitation declined = stored(invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));
        declined.decline(Instant.now());
        invitations.saveAndFlush(declined);
        age(declined.getId(), Duration.ofMinutes(30));

        DeclineCooldownException refused = assertThrows(DeclineCooldownException.class,
                () -> invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));

        assertTrue(refused.getRetryAfter().compareTo(Duration.ofMinutes(29)) > 0
                && refused.getRetryAfter().compareTo(Duration.ofMinutes(31)) < 0, refused.getRetryAfter().toString());
    }

    @Test
    void aDeclineMoreThanAnHourAgoNoLongerBlocks() {
        OrganizationInvitation declined = stored(invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));
        declined.decline(Instant.now());
        invitations.saveAndFlush(declined);
        age(declined.getId(), Duration.ofMinutes(61));

        assertEquals(InvitationStatus.PENDING, invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER).invitation().status());
    }

    @Test
    void theFiftyFirstLiveInvitationIsRefused() {
        fillWithLiveInvitations(50);

        assertThrows(InvitationLimitReachedException.class, () -> invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));

        assertEquals(0, count("select count(*) from organization_invitations where invited_user_id = ?", invitee.getId()));
    }

    @Test
    void expiredInvitationsDoNotCountTowardsTheLimit() {
        fillWithLiveInvitations(50);
        UUID oneOfThem = jdbc.queryForObject("select id from organization_invitations where organization_id = ? limit 1",
                UUID.class, org.getId());
        age(oneOfThem, Duration.ofDays(8));

        assertEquals(InvitationStatus.PENDING, invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER).invitation().status());
    }

    @Test
    void aSuspendedMemberCannotBeInvited() {
        join(invitee, org, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED);

        assertThrows(AlreadyMemberException.class, () -> invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));
        assertEquals(0, count("select count(*) from organization_invitations where invited_user_id = ?", invitee.getId()));
    }

    @Test
    void anInactiveMemberCanBeInvitedAndKeepsTheirInactiveMembershipUntilTheyAccept() {
        join(invitee, org, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE);

        invite(owner, invitee, OrganizationRole.ORGANIZATION_ADMIN);

        assertEquals(MembershipStatus.INACTIVE.name(), jdbc.queryForObject(
                "select status from organization_memberships where user_id = ? and organization_id = ?",
                String.class, invitee.getId(), org.getId()));
    }

    @Test
    void anUnverifiedInviterIsRefused() {
        User unverified = users.saveAndFlush(new User("Una", UUID.randomUUID() + "@example.com", "test-placeholder"));
        join(unverified, org, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);

        assertThrows(com.hotelmanagement.auth.verification.EmailNotVerifiedException.class,
                () -> invite(unverified, invitee, OrganizationRole.ORGANIZATION_MEMBER));
        assertEquals(0, count("select count(*) from organization_invitations where invited_user_id = ?", invitee.getId()));
    }

    @Test
    void anOutsiderOfThisOrganizationGetsNotFoundEvenWithAnOwnerRoleElsewhere() {
        Organization other = organizations.saveAndFlush(new Organization("Other Org " + UUID.randomUUID()));
        User outsider = verifiedUser("Otto Outsider");
        join(outsider, other, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.create(outsider.getId(), org.getId(), invitee.getEmail(), OrganizationRole.ORGANIZATION_MEMBER));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
    }

    // ---- resend ----

    @Test
    void resendAfterTheIntervalIncrementsTheCountExtendsTheExpiryAndIsAudited() {
        OrganizationInvitation stored = stored(invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));
        age(stored.getId(), Duration.ofHours(2));
        Instant oldExpiry = invitations.findById(stored.getId()).orElseThrow().getExpiresAt();
        sender.clear();

        InvitationOutcome outcome = service.resend(owner.getId(), org.getId(), stored.getId());

        assertTrue(outcome.notificationSent());
        assertEquals(2, outcome.invitation().sendCount());
        assertTrue(outcome.invitation().expiresAt().isAfter(oldExpiry));
        assertEquals(1, sender.sent().size());
        assertEquals(1, count("select count(*) from audit_events where subject_id = ? and action = 'INVITATION_RESENT'", stored.getId()));
    }

    @Test
    void resendWithinAnHourIsRefused() {
        OrganizationInvitation stored = stored(invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));
        sender.clear();

        InvitationResendTooSoonException refused = assertThrows(InvitationResendTooSoonException.class,
                () -> service.resend(owner.getId(), org.getId(), stored.getId()));

        assertTrue(refused.getRetryAfter().compareTo(Duration.ofMinutes(59)) > 0);
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void anExpiredButPendingInvitationIsRevivedByResend() {
        OrganizationInvitation stored = stored(invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));
        age(stored.getId(), Duration.ofDays(8));

        InvitationOutcome outcome = service.resend(owner.getId(), org.getId(), stored.getId());

        assertEquals(InvitationStatus.PENDING, outcome.invitation().status());
        assertTrue(outcome.invitation().expiresAt().isAfter(Instant.now().plus(Duration.ofDays(6))));
    }

    @Test
    void revivingAnExpiredInvitationIsRefusedWhenFiftyOthersAreLive() {
        OrganizationInvitation stored = stored(invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));
        age(stored.getId(), Duration.ofDays(8));
        fillWithLiveInvitations(50);

        assertThrows(InvitationLimitReachedException.class, () -> service.resend(owner.getId(), org.getId(), stored.getId()));
    }

    // ---- cancel ----

    @Test
    void cancelRecordsTheRealUserFreesTheSlotAndIsAudited() {
        OrganizationInvitation stored = stored(invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));

        InvitationView view = service.cancel(admin.getId(), org.getId(), stored.getId());

        assertEquals(InvitationStatus.CANCELLED, view.status());
        assertEquals(admin.getId(), view.cancelledBy().id());
        assertFalse(view.cancelledBySystem());
        assertEquals(admin.getId(), jdbc.queryForObject(
                "select cancelled_by_user_id from organization_invitations where id = ?", UUID.class, stored.getId()));
        List<AuditEvent> trail = audits.findBySubjectTypeAndSubjectIdOrderByOccurredAtAsc(AuditSubjectType.INVITATION, stored.getId());
        AuditEvent cancelled = trail.get(trail.size() - 1);
        assertEquals(AuditAction.INVITATION_CANCELLED, cancelled.getAction());
        assertEquals(admin.getId(), cancelled.getActorUserId());
        // The unique pending slot is free again.
        assertEquals(InvitationStatus.PENDING, invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER).invitation().status());
    }

    @Test
    void aClosedInvitationCannotBeCancelledAgain() {
        OrganizationInvitation stored = stored(invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER));
        service.cancel(owner.getId(), org.getId(), stored.getId());

        assertThrows(InvitationNotPendingException.class, () -> service.cancel(owner.getId(), org.getId(), stored.getId()));
    }

    // ---- reads and tenant isolation ----

    @Test
    void listGetAndReceivedShowTheRightInvitationsToTheRightPeople() {
        InvitationOutcome created = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        User other = verifiedUser("Olga Other");
        OrganizationInvitation otherStored = stored(invite(owner, other, OrganizationRole.ORGANIZATION_MEMBER));
        age(otherStored.getId(), Duration.ofDays(8));

        List<InvitationView> all = service.list(admin.getId(), org.getId(), null);
        assertEquals(2, all.size());
        assertEquals(List.of(created.invitation().id()),
                service.list(admin.getId(), org.getId(), InvitationStatus.PENDING).stream().map(InvitationView::id).toList());
        assertEquals(InvitationStatus.EXPIRED, service.get(owner.getId(), org.getId(), otherStored.getId()).status());

        List<ReceivedInvitationView> mine = service.listReceived(invitee.getId());
        assertEquals(1, mine.size());
        assertEquals(created.invitation().id(), mine.get(0).id());
        assertTrue(service.listReceived(other.getId()).isEmpty(), "an expired invitation is not offered");
        assertTrue(service.listReceived(owner.getId()).isEmpty());
    }

    @Test
    void anInvitationOfAnotherOrganizationCannotBeReadResentOrCancelledThroughThisOne() {
        Organization other = organizations.saveAndFlush(new Organization("Other Org " + UUID.randomUUID()));
        User otherOwner = verifiedUser("Olaf Other");
        join(otherOwner, other, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        UUID foreign = service.create(otherOwner.getId(), other.getId(), invitee.getEmail(), OrganizationRole.ORGANIZATION_MEMBER)
                .invitation().id();

        assertEquals(HttpStatus.NOT_FOUND, assertInstanceOf(ResponseStatusException.class,
                assertThrows(ResponseStatusException.class, () -> service.get(owner.getId(), org.getId(), foreign))).getStatusCode());
        assertEquals(1, service.listReceived(invitee.getId()).size());
        assertEquals(0, service.list(owner.getId(), org.getId(), null).size());
        assertNotNull(invitations.findById(foreign).orElseThrow());
        assertThrows(ResponseStatusException.class, () -> service.cancel(owner.getId(), org.getId(), foreign));
    }

    @Test
    void anInvitationOfAnotherOrganizationIsNotResendable() {
        Organization other = organizations.saveAndFlush(new Organization("Other Org " + UUID.randomUUID()));
        User otherOwner = verifiedUser("Olaf Other");
        join(otherOwner, other, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        UUID foreign = service.create(otherOwner.getId(), other.getId(), invitee.getEmail(), OrganizationRole.ORGANIZATION_MEMBER)
                .invitation().id();
        age(foreign, Duration.ofHours(3));

        assertThrows(ResponseStatusException.class, () -> service.resend(owner.getId(), org.getId(), foreign));
    }
}
