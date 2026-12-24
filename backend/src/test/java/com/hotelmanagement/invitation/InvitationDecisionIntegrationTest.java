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
import com.hotelmanagement.auth.verification.EmailNotVerifiedException;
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
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Accept and decline against PostgreSQL with the real repositories, the real database constraints and a fake mail
 * sender. Guarded to hotel_management_test and rolled back after every test.
 *
 * <p>As in InvitationServiceIntegrationTest, a refused request that throws inside the service's transaction joins
 * the test's transaction and marks it rollback-only, so a test keeps such a refusal as its LAST step. Refusals
 * that the service reports AFTER committing its own change (expired, system-cancelled) leave the transaction
 * healthy, so the stored result can be read afterwards. The proof that those changes are really COMMITTED (not
 * just visible to the same transaction) is in InvitationDecisionLockWaitIntegrationTest.
 *
 * <p>Time is the database's wall clock; tests move time by shifting stored timestamps back in SQL.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest
@Import(InvitationServiceIntegrationTest.TestBeans.class)
@Transactional
class InvitationDecisionIntegrationTest {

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
        org = organizations.saveAndFlush(new Organization("Decision Test Org " + UUID.randomUUID()));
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

    private UUID invite(User actor, User target, OrganizationRole role) {
        UUID id = service.create(actor.getId(), org.getId(), target.getEmail(), role).invitation().id();
        sender.clear();
        return id;
    }

    private void sql(String statement, Object... args) {
        entityManager.flush();
        jdbc.update(statement, args);
        entityManager.clear();
    }

    private Map<String, Object> invitationRow(UUID id) {
        entityManager.flush();
        return jdbc.queryForMap("select * from organization_invitations where id = ?", id);
    }

    private List<Map<String, Object>> membershipRows(User user, Organization organization) {
        entityManager.flush();
        return jdbc.queryForList("select * from organization_memberships where user_id = ? and organization_id = ?",
                user.getId(), organization.getId());
    }

    private void age(UUID invitationId, Duration elapsed) {
        double seconds = elapsed.toMillis() / 1000.0;
        sql("update organization_invitations set created_at = created_at - make_interval(secs => ?), "
                + "last_sent_at = last_sent_at - make_interval(secs => ?), "
                + "expires_at = expires_at - make_interval(secs => ?), "
                + "closed_at = closed_at - make_interval(secs => ?), "
                + "updated_at = updated_at - make_interval(secs => ?) where id = ?",
                seconds, seconds, seconds, seconds, seconds, invitationId);
    }

    private List<AuditEvent> trail(AuditSubjectType type, UUID subjectId) {
        entityManager.flush();
        return audits.findBySubjectTypeAndSubjectIdOrderByOccurredAtAsc(type, subjectId);
    }

    private void assertNoAddressesInAuditOf(UUID invitationId) {
        entityManager.flush();
        List<String> details = jdbc.queryForList(
                "select coalesce(details::text, '') from audit_events where organization_id = ?", String.class, org.getId());
        for (String text : details) {
            assertFalse(text.contains("@"), text);
            assertFalse(text.toLowerCase().contains("email"), text);
            assertFalse(text.toLowerCase().contains("token"), text);
            assertFalse(text.toLowerCase().contains("hash"), text);
        }
        assertFalse(details.isEmpty(), "the audit trail for invitationId " + invitationId + " must exist");
    }

    // =========================================================================================== accept

    @Test
    void acceptCreatesTheMembershipClosesTheInvitationAndAuditsBoth() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_ADMIN);
        Instant before = Instant.now().minusSeconds(5);

        InvitationDecisionView view = service.accept(invitee.getId(), invitationId);

        List<Map<String, Object>> rows = membershipRows(invitee, org);
        assertEquals(1, rows.size());
        assertEquals("ACTIVE", rows.get(0).get("status"));
        assertEquals("ORGANIZATION_ADMIN", rows.get(0).get("role"));
        UUID membershipId = (UUID) rows.get(0).get("id");

        Map<String, Object> row = invitationRow(invitationId);
        assertEquals("ACCEPTED", row.get("status"));
        assertEquals(membershipId, row.get("membership_id"));
        assertNotNull(row.get("closed_at"));
        assertNull(row.get("cancelled_by_user_id"));

        assertEquals(invitationId, view.invitationId());
        assertEquals(InvitationStatus.ACCEPTED, view.status());
        assertEquals(org.getId(), view.organizationId());
        assertEquals(membershipId, view.membershipId());
        assertEquals("ACTIVE", view.membershipStatus());
        assertFalse(view.reactivated());
        assertTrue(view.closedAt().isAfter(before));
        assertTrue(sender.sent().isEmpty(), "accepting sends no email");

        List<AuditEvent> invitationTrail = trail(AuditSubjectType.INVITATION, invitationId);
        assertEquals(List.of(AuditAction.INVITATION_CREATED, AuditAction.INVITATION_ACCEPTED),
                invitationTrail.stream().map(AuditEvent::getAction).toList());
        assertEquals(invitee.getId(), invitationTrail.get(1).getActorUserId());
        List<AuditEvent> membershipTrail = trail(AuditSubjectType.MEMBERSHIP, membershipId);
        assertEquals(1, membershipTrail.size());
        assertEquals(AuditAction.MEMBERSHIP_CREATED, membershipTrail.get(0).getAction());
        assertEquals(invitee.getId(), membershipTrail.get(0).getActorUserId());
        assertNoAddressesInAuditOf(invitationId);
    }

    @Test
    void acceptReactivatesAnInactiveMembershipInPlaceWithTheInvitedRole() {
        OrganizationMembership inactive = join(invitee, org, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE);
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_ADMIN);

        InvitationDecisionView view = service.accept(invitee.getId(), invitationId);

        List<Map<String, Object>> rows = membershipRows(invitee, org);
        assertEquals(1, rows.size(), "the existing membership is reused, never duplicated");
        assertEquals(inactive.getId(), rows.get(0).get("id"));
        assertEquals("ACTIVE", rows.get(0).get("status"));
        assertEquals("ORGANIZATION_ADMIN", rows.get(0).get("role"));
        assertTrue(view.reactivated());
        assertEquals(inactive.getId(), view.membershipId());
        assertEquals(inactive.getId(), invitationRow(invitationId).get("membership_id"));
        assertEquals(List.of(AuditAction.MEMBERSHIP_REACTIVATED),
                trail(AuditSubjectType.MEMBERSHIP, inactive.getId()).stream().map(AuditEvent::getAction).toList());
        assertNoAddressesInAuditOf(invitationId);
    }

    @Test
    void anAdminsInvitationReactivatesAnInactiveMember() {
        join(invitee, org, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE);
        UUID invitationId = invite(admin, invitee, OrganizationRole.ORGANIZATION_MEMBER);

        service.accept(invitee.getId(), invitationId);

        assertEquals("ACTIVE", membershipRows(invitee, org).get(0).get("status"));
        assertEquals("ACCEPTED", invitationRow(invitationId).get("status"));
    }

    @Test
    void acceptOnlyEverCreatesAMembershipInTheInvitationsOwnOrganization() {
        Organization other = organizations.saveAndFlush(new Organization("Other Org " + UUID.randomUUID()));
        join(owner, other, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        UUID otherInvitationId = service.create(owner.getId(), other.getId(), invitee.getEmail(),
                OrganizationRole.ORGANIZATION_ADMIN).invitation().id();

        service.accept(invitee.getId(), otherInvitationId);

        assertEquals(1, membershipRows(invitee, other).size());
        assertEquals("ORGANIZATION_ADMIN", membershipRows(invitee, other).get(0).get("role"));
        assertEquals(0, membershipRows(invitee, org).size());
        assertEquals("PENDING", invitationRow(invitationId).get("status"));
    }

    @Test
    void anAcceptedInvitationCanNoLongerBeCancelledByAManager() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        service.accept(invitee.getId(), invitationId);

        assertThrows(InvitationNotPendingException.class, () -> service.cancel(owner.getId(), org.getId(), invitationId));
    }

    // ---- expiry and closed invitations ----

    @Test
    void anExpiredInvitationIsMarkedExpiredAuditedAndRefusedWithoutAMembership() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        age(invitationId, Duration.ofDays(8));

        assertThrows(InvitationExpiredException.class, () -> service.accept(invitee.getId(), invitationId));

        assertEquals("EXPIRED", invitationRow(invitationId).get("status"));
        assertEquals(0, membershipRows(invitee, org).size());
        List<AuditEvent> events = trail(AuditSubjectType.INVITATION, invitationId);
        AuditEvent last = events.get(events.size() - 1);
        assertEquals(AuditAction.INVITATION_EXPIRED, last.getAction());
        assertNull(last.getActorUserId());
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void anExpiredInvitationFreesTheSlotSoTheUserCanBeInvitedAgain() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        age(invitationId, Duration.ofDays(8));
        assertThrows(InvitationExpiredException.class, () -> service.accept(invitee.getId(), invitationId));

        UUID second = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);

        assertEquals("PENDING", invitationRow(second).get("status"));
    }

    @Test
    void aSecondAcceptIsRefusedWithoutChangingAnything() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        service.accept(invitee.getId(), invitationId);
        Object membershipId = membershipRows(invitee, org).get(0).get("id");

        assertThrows(InvitationNotPendingException.class, () -> service.accept(invitee.getId(), invitationId));

        assertEquals(membershipId, invitationRow(invitationId).get("membership_id"));
    }

    @Test
    void aDeclinedInvitationCannotBeAccepted() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        service.decline(invitee.getId(), invitationId);

        assertThrows(InvitationNotPendingException.class, () -> service.accept(invitee.getId(), invitationId));
    }

    @Test
    void aCancelledInvitationCannotBeAccepted() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        service.cancel(owner.getId(), org.getId(), invitationId);

        assertThrows(InvitationNotPendingException.class, () -> service.accept(invitee.getId(), invitationId));
    }

    // ---- who may accept ----

    @Test
    void someoneElseCannotAcceptAndLearnsNothing() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        User stranger = verifiedUser("Sam Stranger");

        ResponseStatusException someoneElses = assertThrows(ResponseStatusException.class,
                () -> service.accept(stranger.getId(), invitationId));
        ResponseStatusException unknown = assertThrows(ResponseStatusException.class,
                () -> service.accept(stranger.getId(), UUID.randomUUID()));

        assertEquals(HttpStatus.NOT_FOUND, someoneElses.getStatusCode());
        assertEquals(someoneElses.getStatusCode(), unknown.getStatusCode());
        assertEquals(someoneElses.getReason(), unknown.getReason());
    }

    @Test
    void theInviterAndOtherManagersCannotAcceptOnBehalfOfTheInvitee() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.accept(owner.getId(), invitationId));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
    }

    @Test
    void anUnverifiedInviteeMustVerifyBeforeAccepting() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        sql("update users set email_verified = false where id = ?", invitee.getId());

        assertThrows(EmailNotVerifiedException.class, () -> service.accept(invitee.getId(), invitationId));
    }

    @Test
    void anInvitationForAnEmailTheUserNoLongerHasIsNotFound() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        sql("update users set email = ? where id = ?", "moved-" + UUID.randomUUID() + "@example.com", invitee.getId());

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.accept(invitee.getId(), invitationId));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
    }

    // ---- inviter re-check ----

    @Test
    void ifTheInviterWasRemovedTheInvitationIsCancelledBySystemAndNoMembershipIsCreated() {
        UUID invitationId = invite(admin, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        sql("update organization_memberships set status = 'INACTIVE' where user_id = ? and organization_id = ?",
                admin.getId(), org.getId());

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitationId));

        Map<String, Object> row = invitationRow(invitationId);
        assertEquals("CANCELLED", row.get("status"));
        assertNull(row.get("cancelled_by_user_id"), "a system cancellation names no user");
        assertNotNull(row.get("closed_at"));
        assertEquals(0, membershipRows(invitee, org).size());
        List<AuditEvent> events = trail(AuditSubjectType.INVITATION, invitationId);
        AuditEvent last = events.get(events.size() - 1);
        assertEquals(AuditAction.INVITATION_CANCELLED, last.getAction());
        assertNull(last.getActorUserId());
        assertEquals("SYSTEM", last.getDetails().get("initiator"));
        assertEquals("INVITER_NOT_AUTHORIZED", last.getDetails().get("reason"));
    }

    @Test
    void ifTheInviterWasDemotedBelowTheInvitedRoleTheInvitationIsCancelledBySystem() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_ADMIN);
        sql("update organization_memberships set role = 'ORGANIZATION_ADMIN' where user_id = ? and organization_id = ?",
                owner.getId(), org.getId());

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitationId));

        assertEquals("CANCELLED", invitationRow(invitationId).get("status"));
        assertEquals(0, membershipRows(invitee, org).size());
    }

    @Test
    void ifTheInviterIsNoLongerVerifiedTheInvitationIsCancelledBySystem() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        sql("update users set email_verified = false where id = ?", owner.getId());

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitationId));

        assertEquals("CANCELLED", invitationRow(invitationId).get("status"));
    }

    @Test
    void anAdminMayNotReactivateAMembershipWhoseRoleBecameAdminAfterTheInvitation() {
        OrganizationMembership inactive = join(invitee, org, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE);
        UUID invitationId = invite(admin, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        sql("update organization_memberships set role = 'ORGANIZATION_ADMIN' where id = ?", inactive.getId());

        assertThrows(InviterNoLongerAuthorizedException.class, () -> service.accept(invitee.getId(), invitationId));

        Map<String, Object> membership = membershipRows(invitee, org).get(0);
        assertEquals("INACTIVE", membership.get("status"));
        assertEquals("ORGANIZATION_ADMIN", membership.get("role"));
        assertEquals("CANCELLED", invitationRow(invitationId).get("status"));
    }

    // ---- membership state ----

    @Test
    void ifTheUserBecameAnActiveMemberMeanwhileTheInvitationIsCancelledBySystem() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_ADMIN);
        join(invitee, org, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);   // e.g. a direct add

        assertThrows(AlreadyMemberException.class, () -> service.accept(invitee.getId(), invitationId));

        assertEquals("CANCELLED", invitationRow(invitationId).get("status"));
        assertNull(invitationRow(invitationId).get("cancelled_by_user_id"));
        List<Map<String, Object>> rows = membershipRows(invitee, org);
        assertEquals(1, rows.size());
        assertEquals("ORGANIZATION_MEMBER", rows.get(0).get("role"), "the existing membership is untouched");
    }

    @Test
    void aSuspendedMembershipIsRefusedWithTheDedicatedExceptionAndNothingChanges() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        sql("insert into organization_memberships (id, user_id, organization_id, role, status, created_at, updated_at) "
                + "values (?, ?, ?, 'ORGANIZATION_MEMBER', 'SUSPENDED', now(), now())",
                UUID.randomUUID(), invitee.getId(), org.getId());

        assertThrows(MembershipSuspendedException.class, () -> service.accept(invitee.getId(), invitationId));
    }

    // =========================================================================================== decline

    @Test
    void declineClosesTheInvitationCreatesNoMembershipAndAudits() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);

        InvitationDecisionView view = service.decline(invitee.getId(), invitationId);

        Map<String, Object> row = invitationRow(invitationId);
        assertEquals("DECLINED", row.get("status"));
        assertNotNull(row.get("closed_at"));
        assertNull(row.get("membership_id"));
        assertNull(row.get("cancelled_by_user_id"));
        assertEquals(0, membershipRows(invitee, org).size());
        assertEquals(InvitationStatus.DECLINED, view.status());
        assertNull(view.membershipId());
        assertTrue(sender.sent().isEmpty());
        List<AuditEvent> events = trail(AuditSubjectType.INVITATION, invitationId);
        assertEquals(List.of(AuditAction.INVITATION_CREATED, AuditAction.INVITATION_DECLINED),
                events.stream().map(AuditEvent::getAction).toList());
        assertEquals(invitee.getId(), events.get(1).getActorUserId());
        assertNoAddressesInAuditOf(invitationId);
    }

    @Test
    void anUnverifiedInviteeMayStillDecline() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        sql("update users set email_verified = false where id = ?", invitee.getId());

        service.decline(invitee.getId(), invitationId);

        assertEquals("DECLINED", invitationRow(invitationId).get("status"));
    }

    @Test
    void declineWorksEvenIfTheInviterIsGone() {
        UUID invitationId = invite(admin, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        sql("update organization_memberships set status = 'INACTIVE' where user_id = ? and organization_id = ?",
                admin.getId(), org.getId());

        service.decline(invitee.getId(), invitationId);

        assertEquals("DECLINED", invitationRow(invitationId).get("status"));
    }

    @Test
    void aDeclineStartsTheCooldownDuringWhichTheUserCannotBeInvitedAgain() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        service.decline(invitee.getId(), invitationId);

        DeclineCooldownException cooldown = assertThrows(DeclineCooldownException.class,
                () -> service.create(owner.getId(), org.getId(), invitee.getEmail(), OrganizationRole.ORGANIZATION_MEMBER));

        assertTrue(cooldown.getRetryAfter().compareTo(Duration.ZERO) > 0);
        assertTrue(cooldown.getRetryAfter().compareTo(Duration.ofHours(1)) <= 0);
    }

    @Test
    void afterTheCooldownTheUserCanBeInvitedAgain() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        service.decline(invitee.getId(), invitationId);
        age(invitationId, Duration.ofMinutes(61));

        UUID second = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);

        assertEquals("PENDING", invitationRow(second).get("status"));
    }

    @Test
    void decliningAnExpiredInvitationMarksItExpiredAndReportsGone() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        age(invitationId, Duration.ofDays(8));

        assertThrows(InvitationExpiredException.class, () -> service.decline(invitee.getId(), invitationId));

        assertEquals("EXPIRED", invitationRow(invitationId).get("status"));
        assertNull(invitationRow(invitationId).get("closed_at"));
    }

    @Test
    void aSecondDeclineIsRefused() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        service.decline(invitee.getId(), invitationId);

        assertThrows(InvitationNotPendingException.class, () -> service.decline(invitee.getId(), invitationId));
    }

    @Test
    void someoneElseCannotDeclineAndLearnsNothing() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        User stranger = verifiedUser("Sam Stranger");

        ResponseStatusException refused = assertThrows(ResponseStatusException.class,
                () -> service.decline(stranger.getId(), invitationId));

        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
    }

    @Test
    void theInvitationsAreStillListedForTheInviteeUntilTheyDecideAndNotAfter() {
        UUID invitationId = invite(owner, invitee, OrganizationRole.ORGANIZATION_MEMBER);
        assertEquals(1, service.listReceived(invitee.getId()).size());

        service.decline(invitee.getId(), invitationId);

        assertEquals(0, service.listReceived(invitee.getId()).size());
        InvitationView managerView = service.get(owner.getId(), org.getId(), invitationId);
        assertEquals(InvitationStatus.DECLINED, managerView.status());
        assertInstanceOf(InvitationView.class, managerView);
    }
}
