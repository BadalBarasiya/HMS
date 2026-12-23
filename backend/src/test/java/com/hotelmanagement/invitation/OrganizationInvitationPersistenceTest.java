package com.hotelmanagement.invitation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import com.hotelmanagement.testsupport.RequireTestDatabase;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Checks the V6 tables against a real PostgreSQL database: that invitations and audit events are stored
 * and read back correctly, that the repository queries return the right rows, and that the database
 * itself enforces the rules the design relies on (one pending invitation per user and organization, no
 * ACCEPTED invitation at or after its expiry, an append-only audit log).
 *
 * <p>Same pattern as OrganizationMembershipPersistenceTest: guarded to hotel_management_test, and every
 * test runs in a transaction that is rolled back, so no data is kept. A statement that violates a
 * constraint aborts the PostgreSQL transaction, so each such test makes the violation its last step (or
 * uses a savepoint to look at the data afterwards).
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest
@Transactional
class OrganizationInvitationPersistenceTest {

    private static final Instant T0 = Instant.parse("2026-12-22T00:00:00Z");

    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired OrganizationMembershipRepository memberships;
    @Autowired OrganizationInvitationRepository invitations;
    @Autowired AuditEventRepository audits;
    @Autowired JdbcTemplate jdbc;
    @PersistenceContext EntityManager entityManager;

    // ----- helpers ----------------------------------------------------------------------------------

    private User newUser() {
        return users.saveAndFlush(new User("Test User", UUID.randomUUID() + "@example.com", "test-placeholder"));
    }

    private Organization newOrganization() {
        return organizations.saveAndFlush(new Organization("Test Organization " + UUID.randomUUID()));
    }

    private OrganizationInvitation invite(
            Organization organization, User invitee, User inviter, OrganizationRole role, Instant sentAt) {
        return invitations.saveAndFlush(OrganizationInvitation.create(organization, invitee, role, inviter, sentAt));
    }

    private OrganizationInvitation inviteMember(Organization organization, User invitee, User inviter, Instant sentAt) {
        return invite(organization, invitee, inviter, OrganizationRole.ORGANIZATION_MEMBER, sentAt);
    }

    private OrganizationInvitation declined(
            Organization organization, User invitee, User inviter, Instant sentAt, Instant declinedAt) {
        OrganizationInvitation invitation = inviteMember(organization, invitee, inviter, sentAt);
        invitation.decline(declinedAt);
        return invitations.saveAndFlush(invitation);
    }

    private OrganizationInvitation cancelled(
            Organization organization, User invitee, User inviter, Instant sentAt, Instant cancelledAt) {
        OrganizationInvitation invitation = inviteMember(organization, invitee, inviter, sentAt);
        invitation.cancel(cancelledAt, inviter);
        return invitations.saveAndFlush(invitation);
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** Inserts an ACCEPTED invitation row with plain SQL, bypassing the entity's own checks. */
    private void insertAcceptedRow(
            Organization organization, User invitee, User inviter, Instant createdAt, Instant expiresAt, Instant closedAt) {
        jdbc.update("insert into organization_invitations "
                        + "(id, organization_id, invited_user_id, invited_email, role, status, invited_by_user_id, "
                        + "created_at, last_sent_at, send_count, expires_at, closed_at, updated_at) "
                        + "values (?, ?, ?, ?, 'ORGANIZATION_MEMBER', 'ACCEPTED', ?, ?, ?, 1, ?, ?, ?)",
                UUID.randomUUID(), organization.getId(), invitee.getId(), invitee.getEmail(), inviter.getId(),
                utc(createdAt), utc(createdAt), utc(expiresAt), utc(closedAt), utc(closedAt));
    }

    /** Inserts an invitation row with plain SQL, so the database's own CHECK constraints are what answer. */
    private void insertRawRow(
            Organization organization, User invitee, User inviter, String status, Instant closedAt, User cancelledBy) {
        jdbc.update("insert into organization_invitations "
                        + "(id, organization_id, invited_user_id, invited_email, role, status, invited_by_user_id, "
                        + "created_at, last_sent_at, send_count, expires_at, closed_at, cancelled_by_user_id, updated_at) "
                        + "values (?, ?, ?, ?, 'ORGANIZATION_MEMBER', ?, ?, ?, ?, 1, ?, ?::timestamptz, ?::uuid, ?)",
                UUID.randomUUID(), organization.getId(), invitee.getId(), invitee.getEmail(), status, inviter.getId(),
                utc(T0), utc(T0), utc(T0.plus(Duration.ofDays(7))),
                closedAt == null ? null : utc(closedAt).toString(),
                cancelledBy == null ? null : cancelledBy.getId().toString(),
                utc(T0));
    }

    private static String violationText(Throwable failure) {
        return failure.getMessage() + " | " + NestedExceptionUtils.getMostSpecificCause(failure).getMessage();
    }

    private AuditEvent audit(Organization organization, User actor, UUID subjectId, Map<String, ?> details) {
        return audits.save(AuditEvent.of(T0, actor == null ? null : actor.getId(), AuditAction.INVITATION_CREATED,
                organization == null ? null : organization.getId(), AuditSubjectType.INVITATION, subjectId, details));
    }

    // ----- saving and reloading invitations ----------------------------------------------------------

    @Test
    void savesAndReloadsAPendingInvitationWithEveryField() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();
        UUID id = invite(organization, invitee, inviter, OrganizationRole.ORGANIZATION_ADMIN, T0).getId();

        flushAndClear();
        OrganizationInvitation loaded = invitations.findById(id).orElseThrow();

        assertEquals(organization.getId(), loaded.getOrganization().getId());
        assertEquals(invitee.getId(), loaded.getInvitedUser().getId());
        assertEquals(invitee.getEmail(), loaded.getInvitedEmail());
        assertEquals(OrganizationRole.ORGANIZATION_ADMIN, loaded.getRole());
        assertEquals(InvitationStatus.PENDING, loaded.getStatus());
        assertEquals(inviter.getId(), loaded.getInvitedBy().getId());
        assertEquals(T0, loaded.getCreatedAt());
        assertEquals(T0, loaded.getLastSentAt());
        assertEquals(1, loaded.getSendCount());
        assertEquals(T0.plus(Duration.ofDays(7)), loaded.getExpiresAt());
        assertNull(loaded.getClosedAt());
        assertNull(loaded.getCancelledBy());
        assertNull(loaded.getMembership());
        assertEquals(T0, loaded.getUpdatedAt());
    }

    @Test
    void anAcceptedInvitationKeepsItsMembership() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();
        OrganizationInvitation invitation = invite(organization, invitee, inviter, OrganizationRole.ORGANIZATION_ADMIN, T0);
        OrganizationMembership membership = memberships.saveAndFlush(new OrganizationMembership(
                invitee, organization, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE));
        invitation.accept(T0.plus(Duration.ofDays(2)), membership);
        invitations.saveAndFlush(invitation);
        UUID id = invitation.getId();

        flushAndClear();
        OrganizationInvitation loaded = invitations.findById(id).orElseThrow();

        assertEquals(InvitationStatus.ACCEPTED, loaded.getStatus());
        assertEquals(T0.plus(Duration.ofDays(2)), loaded.getClosedAt());
        assertEquals(membership.getId(), loaded.getMembership().getId());
    }

    @Test
    void declinedAndCancelledInvitationsRecordWhoAndWhen() {
        Organization organization = newOrganization();
        User inviter = newUser();
        UUID declinedId = declined(organization, newUser(), inviter, T0, T0.plusSeconds(600)).getId();
        UUID cancelledId = cancelled(organization, newUser(), inviter, T0, T0.plusSeconds(900)).getId();

        flushAndClear();
        OrganizationInvitation declinedLoaded = invitations.findById(declinedId).orElseThrow();
        OrganizationInvitation cancelledLoaded = invitations.findById(cancelledId).orElseThrow();

        assertEquals(InvitationStatus.DECLINED, declinedLoaded.getStatus());
        assertEquals(T0.plusSeconds(600), declinedLoaded.getClosedAt());
        assertNull(declinedLoaded.getCancelledBy());
        assertEquals(InvitationStatus.CANCELLED, cancelledLoaded.getStatus());
        assertEquals(T0.plusSeconds(900), cancelledLoaded.getClosedAt());
        assertEquals(inviter.getId(), cancelledLoaded.getCancelledBy().getId());
    }

    // ----- V7: system-initiated cancellation -------------------------------------------------------------------

    @Test
    void systemCancelledInvitationIsStoredWithoutACancellingUser() {
        Organization organization = newOrganization();
        OrganizationInvitation invitation = inviteMember(organization, newUser(), newUser(), T0);
        Instant at = T0.plusSeconds(900);
        invitation.cancelBySystem(at);
        invitations.saveAndFlush(invitation);
        UUID id = invitation.getId();

        flushAndClear();
        OrganizationInvitation loaded = invitations.findById(id).orElseThrow();

        assertEquals(InvitationStatus.CANCELLED, loaded.getStatus());
        assertEquals(at, loaded.getClosedAt());
        assertEquals(at, loaded.getUpdatedAt());
        assertNull(loaded.getCancelledBy());
        assertTrue(loaded.isCancelledBySystem());
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from organization_invitations where id = ? and status = 'CANCELLED' "
                        + "and cancelled_by_user_id is null and closed_at is not null", Integer.class, id));
    }

    @Test
    void userCancelledInvitationStillStoresTheRealCancellingUser() {
        Organization organization = newOrganization();
        User inviter = newUser();
        User otherManager = newUser();
        OrganizationInvitation invitation = inviteMember(organization, newUser(), inviter, T0);
        invitation.cancel(T0.plusSeconds(900), otherManager);
        invitations.saveAndFlush(invitation);
        UUID id = invitation.getId();

        flushAndClear();
        OrganizationInvitation loaded = invitations.findById(id).orElseThrow();

        assertEquals(otherManager.getId(), loaded.getCancelledBy().getId());
        assertFalse(loaded.isCancelledBySystem());
        assertEquals(otherManager.getId(), jdbc.queryForObject(
                "select cancelled_by_user_id from organization_invitations where id = ?", UUID.class, id));
    }

    @Test
    void aSystemCancelledInvitationFreesTheSlotForANewPendingOne() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();
        OrganizationInvitation first = inviteMember(organization, invitee, inviter, T0);
        first.cancelBySystem(T0.plusSeconds(60));
        invitations.saveAndFlush(first);

        OrganizationInvitation second = inviteMember(organization, invitee, inviter, T0.plusSeconds(120));

        assertEquals(InvitationStatus.PENDING, second.getStatus());
    }

    @Test
    void anAuditEventForASystemCancellationHasNoActor() {
        Organization organization = newOrganization();
        OrganizationInvitation invitation = inviteMember(organization, newUser(), newUser(), T0);
        invitation.cancelBySystem(T0.plusSeconds(60));
        invitations.saveAndFlush(invitation);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("initiator", "SYSTEM");
        details.put("reason", "INVITER_NO_LONGER_AUTHORIZED");
        audits.save(AuditEvent.of(T0.plusSeconds(60), null, AuditAction.INVITATION_CANCELLED,
                organization.getId(), AuditSubjectType.INVITATION, invitation.getId(), details));

        flushAndClear();
        AuditEvent loaded = audits.findBySubjectTypeAndSubjectIdOrderByOccurredAtAsc(
                AuditSubjectType.INVITATION, invitation.getId()).get(0);

        assertNull(loaded.getActorUserId());
        assertEquals(AuditAction.INVITATION_CANCELLED, loaded.getAction());
        assertEquals(organization.getId(), loaded.getOrganizationId());
        assertEquals("SYSTEM", loaded.getDetails().get("initiator"));
        assertEquals("INVITER_NO_LONGER_AUTHORIZED", loaded.getDetails().get("reason"));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from audit_events where subject_id = ? and actor_user_id is null", Integer.class,
                invitation.getId()));
    }

    @Test
    void migrationV7IsAppliedAndReplacedTheOldCancelledByConstraint() {
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '7' and success", Integer.class));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from pg_constraint where conrelid = 'organization_invitations'::regclass "
                        + "and conname = 'organization_invitations_cancelled_by_consistency'", Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from pg_constraint where conrelid = 'organization_invitations'::regclass "
                        + "and conname = 'organization_invitations_cancelled_by_only_when_cancelled'", Integer.class));
        // The rest of the invitation rules are untouched.
        for (String kept : List.of("organization_invitations_closed_consistency",
                "organization_invitations_accepted_before_expiry",
                "organization_invitations_membership_only_when_accepted")) {
            assertEquals(1, jdbc.queryForObject(
                    "select count(*) from pg_constraint where conrelid = 'organization_invitations'::regclass "
                            + "and conname = ?", Integer.class, kept), kept);
        }
    }

    @Test
    void theDatabaseAcceptsASystemCancelledRowAndStillRequiresClosedAtForCancelled() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();

        // Control: CANCELLED, closed, no cancelling user (system) is now accepted.
        insertRawRow(organization, invitee, inviter, "CANCELLED", T0.plusSeconds(60), null);
        // Control: CANCELLED, closed, with a cancelling user is still accepted.
        insertRawRow(organization, invitee, inviter, "CANCELLED", T0.plusSeconds(60), inviter);

        DataIntegrityViolationException failure = assertThrows(DataIntegrityViolationException.class,
                () -> insertRawRow(organization, invitee, inviter, "CANCELLED", null, null));

        assertTrue(violationText(failure).contains("organization_invitations_closed_consistency"),
                violationText(failure));
    }

    @Test
    void theDatabaseRejectsACancellingUserOnAnInvitationThatIsNotCancelled() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();

        DataIntegrityViolationException failure = assertThrows(DataIntegrityViolationException.class,
                () -> insertRawRow(organization, invitee, inviter, "PENDING", null, inviter));

        assertTrue(violationText(failure).contains("organization_invitations_cancelled_by_only_when_cancelled"),
                violationText(failure));
    }

    @Test
    void theDatabaseRejectsACancellingUserOnADeclinedInvitation() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();

        DataIntegrityViolationException failure = assertThrows(DataIntegrityViolationException.class,
                () -> insertRawRow(organization, invitee, inviter, "DECLINED", T0.plusSeconds(60), inviter));

        assertTrue(violationText(failure).contains("organization_invitations_cancelled_by_only_when_cancelled"),
                violationText(failure));
    }

    @Test
    void resendIsStoredWithTheNewSendTimeCountAndExpiry() {
        Organization organization = newOrganization();
        OrganizationInvitation invitation = inviteMember(organization, newUser(), newUser(), T0);
        Instant resentAt = T0.plus(Duration.ofHours(2));
        invitation.resend(resentAt);
        invitations.saveAndFlush(invitation);
        UUID id = invitation.getId();

        flushAndClear();
        OrganizationInvitation loaded = invitations.findById(id).orElseThrow();

        assertEquals(T0, loaded.getCreatedAt());
        assertEquals(resentAt, loaded.getLastSentAt());
        assertEquals(2, loaded.getSendCount());
        assertEquals(resentAt.plus(Duration.ofDays(7)), loaded.getExpiresAt());
        assertEquals(InvitationStatus.PENDING, loaded.getStatus());
    }

    @Test
    void anAcceptedInvitationSurvivesItsMembershipBeingRemoved() {
        Organization organization = newOrganization();
        User invitee = newUser();
        OrganizationInvitation invitation = inviteMember(organization, invitee, newUser(), T0);
        OrganizationMembership membership = memberships.saveAndFlush(new OrganizationMembership(
                invitee, organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE));
        invitation.accept(T0.plusSeconds(60), membership);
        invitations.saveAndFlush(invitation);
        UUID invitationId = invitation.getId();
        UUID membershipId = membership.getId();
        flushAndClear();

        // The membership service removes memberships with a real DELETE; the invitation must not block it.
        assertEquals(1, jdbc.update("delete from organization_memberships where id = ?", membershipId));
        OrganizationInvitation loaded = invitations.findById(invitationId).orElseThrow();

        assertEquals(InvitationStatus.ACCEPTED, loaded.getStatus());
        assertNull(loaded.getMembership());
    }

    // ----- one pending invitation per user and organization -------------------------------------------

    @Test
    void rejectsASecondPendingInvitationForTheSameUserAndOrganization() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();
        inviteMember(organization, invitee, inviter, T0);
        OrganizationInvitation second = OrganizationInvitation.create(
                organization, invitee, OrganizationRole.ORGANIZATION_ADMIN, inviter, T0.plusSeconds(5));

        DataIntegrityViolationException failure =
                assertThrows(DataIntegrityViolationException.class, () -> invitations.saveAndFlush(second));

        assertTrue(violationText(failure).contains("organization_invitations_one_pending_idx"), violationText(failure));
    }

    @Test
    void anExpiredInvitationStillStoredAsPendingKeepsHoldingTheSlotUntilItIsMarkedExpired() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();
        OrganizationInvitation old = inviteMember(organization, invitee, inviter, T0);
        Instant afterExpiry = old.getExpiresAt().plusSeconds(1);
        OrganizationInvitation replacement = OrganizationInvitation.create(
                organization, invitee, OrganizationRole.ORGANIZATION_MEMBER, inviter, afterExpiry);

        // Services must write the EXPIRED marker first; without it the database refuses the new invitation.
        DataIntegrityViolationException failure =
                assertThrows(DataIntegrityViolationException.class, () -> invitations.saveAndFlush(replacement));

        assertTrue(violationText(failure).contains("organization_invitations_one_pending_idx"), violationText(failure));
    }

    @Test
    void markingAnExpiredInvitationFreesTheSlotForANewOne() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();
        OrganizationInvitation old = inviteMember(organization, invitee, inviter, T0);
        Instant afterExpiry = old.getExpiresAt().plusSeconds(1);

        old.markExpired(afterExpiry);
        invitations.saveAndFlush(old);
        OrganizationInvitation replacement = inviteMember(organization, invitee, inviter, afterExpiry);

        assertEquals(InvitationStatus.EXPIRED, invitations.findById(old.getId()).orElseThrow().getStatus());
        assertNull(invitations.findById(old.getId()).orElseThrow().getClosedAt());
        assertEquals(InvitationStatus.PENDING, replacement.getStatus());
    }

    @Test
    void allowsPendingInvitationsThatDoNotCollide() {
        Organization first = newOrganization();
        Organization second = newOrganization();
        User invitee = newUser();
        User other = newUser();
        User inviter = newUser();

        inviteMember(first, invitee, inviter, T0);
        inviteMember(second, invitee, inviter, T0);            // same user, other organization
        inviteMember(first, other, inviter, T0);               // other user, same organization

        assertTrue(invitations.findByOrganizationIdAndInvitedUserIdAndStatus(
                first.getId(), invitee.getId(), InvitationStatus.PENDING).isPresent());
        assertTrue(invitations.findByOrganizationIdAndInvitedUserIdAndStatus(
                second.getId(), invitee.getId(), InvitationStatus.PENDING).isPresent());
        assertEquals(2, invitations.findByOrganizationIdOrderByCreatedAtDesc(first.getId()).size());
    }

    @Test
    void allowsANewInvitationOnceThePreviousOneIsClosed() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();

        declined(organization, invitee, inviter, T0, T0.plusSeconds(60));
        cancelled(organization, invitee, inviter, T0.plusSeconds(3600), T0.plusSeconds(3660));
        OrganizationInvitation latest = inviteMember(organization, invitee, inviter, T0.plusSeconds(7200));

        assertEquals(InvitationStatus.PENDING, latest.getStatus());
        assertEquals(3, invitations.findByOrganizationIdOrderByCreatedAtDesc(organization.getId()).size());
    }

    // ----- ACCEPTED can never be at or after expiry ------------------------------------------------------

    @Test
    void theDatabaseRejectsAnAcceptedInvitationClosedExactlyAtItsExpiry() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();
        Instant expiresAt = T0.plus(Duration.ofDays(7));

        // Control: closed one second before expiry is accepted by the database.
        insertAcceptedRow(organization, invitee, inviter, T0, expiresAt, expiresAt.minusSeconds(1));

        DataIntegrityViolationException failure = assertThrows(DataIntegrityViolationException.class,
                () -> insertAcceptedRow(organization, invitee, inviter, T0, expiresAt, expiresAt));

        assertTrue(violationText(failure).contains("organization_invitations_accepted_before_expiry"),
                violationText(failure));
    }

    @Test
    void theDatabaseRejectsAnAcceptedInvitationClosedAfterItsExpiry() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User inviter = newUser();
        Instant expiresAt = T0.plus(Duration.ofDays(7));

        insertAcceptedRow(organization, invitee, inviter, T0, expiresAt, expiresAt.minusSeconds(1));

        DataIntegrityViolationException failure = assertThrows(DataIntegrityViolationException.class,
                () -> insertAcceptedRow(organization, invitee, inviter, T0, expiresAt, expiresAt.plus(Duration.ofDays(1))));

        assertTrue(violationText(failure).contains("organization_invitations_accepted_before_expiry"),
                violationText(failure));
    }

    // ----- audit events ----------------------------------------------------------------------------------

    @Test
    void savesAnAuditEventAndReadsItsJsonbDetailsBack() {
        Organization organization = newOrganization();
        User actor = newUser();
        UUID subjectId = UUID.randomUUID();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("role", "ORGANIZATION_ADMIN");
        details.put("sendCount", 2);
        details.put("wasExpired", true);
        UUID id = audit(organization, actor, subjectId, details).getId();

        flushAndClear();
        List<AuditEvent> events =
                audits.findBySubjectTypeAndSubjectIdOrderByOccurredAtAsc(AuditSubjectType.INVITATION, subjectId);

        assertEquals(1, events.size());
        AuditEvent loaded = events.get(0);
        assertEquals(id, loaded.getId());
        assertEquals(T0, loaded.getOccurredAt());
        assertEquals(actor.getId(), loaded.getActorUserId());
        assertEquals(AuditAction.INVITATION_CREATED, loaded.getAction());
        assertEquals(organization.getId(), loaded.getOrganizationId());
        assertEquals("ORGANIZATION_ADMIN", loaded.getDetails().get("role"));
        assertEquals(2, ((Number) loaded.getDetails().get("sendCount")).intValue());
        assertEquals(Boolean.TRUE, loaded.getDetails().get("wasExpired"));
    }

    @Test
    void detailsAreStoredAsARealJsonbObjectNotAJsonString() {
        UUID subjectId = UUID.randomUUID();
        UUID id = audit(null, null, subjectId, Map.of("role", "ORGANIZATION_MEMBER")).getId();
        entityManager.flush();

        assertEquals("object", jdbc.queryForObject(
                "select jsonb_typeof(details) from audit_events where id = ?", String.class, id));
        assertEquals("ORGANIZATION_MEMBER", jdbc.queryForObject(
                "select details ->> 'role' from audit_events where id = ?", String.class, id));
    }

    @Test
    void anAuditEventWithoutDetailsOrActorIsStoredWithNulls() {
        UUID subjectId = UUID.randomUUID();
        UUID id = audit(null, null, subjectId, null).getId();

        flushAndClear();
        AuditEvent loaded = audits.findBySubjectTypeAndSubjectIdOrderByOccurredAtAsc(
                AuditSubjectType.INVITATION, subjectId).get(0);

        assertEquals(id, loaded.getId());
        assertNull(loaded.getDetails());
        assertNull(loaded.getActorUserId());
        assertNull(loaded.getOrganizationId());
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from audit_events where id = ? and details is null", Integer.class, id));
    }

    @Test
    void auditEventsForARecordAreReturnedOldestFirstAndPerOrganizationNewestFirst() {
        Organization organization = newOrganization();
        UUID subjectId = UUID.randomUUID();
        audits.save(AuditEvent.of(T0.plusSeconds(20), null, AuditAction.INVITATION_RESENT, organization.getId(),
                AuditSubjectType.INVITATION, subjectId, null));
        audits.save(AuditEvent.of(T0, null, AuditAction.INVITATION_CREATED, organization.getId(),
                AuditSubjectType.INVITATION, subjectId, null));
        audits.save(AuditEvent.of(T0.plusSeconds(40), null, AuditAction.INVITATION_ACCEPTED, organization.getId(),
                AuditSubjectType.INVITATION, subjectId, null));
        Organization anotherOrganization = newOrganization();
        audits.save(AuditEvent.of(T0.plusSeconds(10), null, AuditAction.INVITATION_CREATED,
                anotherOrganization.getId(), AuditSubjectType.INVITATION, UUID.randomUUID(), null));
        flushAndClear();

        List<AuditAction> history = audits.findBySubjectTypeAndSubjectIdOrderByOccurredAtAsc(
                AuditSubjectType.INVITATION, subjectId).stream().map(AuditEvent::getAction).toList();
        List<AuditAction> byOrganization = audits.findByOrganizationIdOrderByOccurredAtDesc(organization.getId())
                .stream().map(AuditEvent::getAction).toList();

        assertEquals(List.of(AuditAction.INVITATION_CREATED, AuditAction.INVITATION_RESENT,
                AuditAction.INVITATION_ACCEPTED), history);
        assertEquals(List.of(AuditAction.INVITATION_ACCEPTED, AuditAction.INVITATION_RESENT,
                AuditAction.INVITATION_CREATED), byOrganization);
    }

    @Test
    void theDatabaseRefusesToUpdateAnAuditEvent() {
        UUID id = audit(null, null, UUID.randomUUID(), null).getId();
        entityManager.flush();
        jdbc.execute("savepoint before_change");

        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> jdbc.update("update audit_events set action = 'EMAIL_VERIFIED' where id = ?", id));

        assertTrue(violationText(failure).contains("audit_events is append-only"), violationText(failure));
        jdbc.execute("rollback to savepoint before_change");
        assertEquals("INVITATION_CREATED", jdbc.queryForObject(
                "select action from audit_events where id = ?", String.class, id));
    }

    @Test
    void theDatabaseRefusesToDeleteAnAuditEvent() {
        UUID id = audit(null, null, UUID.randomUUID(), null).getId();
        entityManager.flush();
        jdbc.execute("savepoint before_change");

        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> jdbc.update("delete from audit_events where id = ?", id));

        assertTrue(violationText(failure).contains("audit_events is append-only"), violationText(failure));
        jdbc.execute("rollback to savepoint before_change");
        assertEquals(1, jdbc.queryForObject("select count(*) from audit_events where id = ?", Integer.class, id));
    }

    // ----- repository queries ----------------------------------------------------------------------------

    @Test
    void findsAnInvitationOnlyForItsInvitedUserAndItsOrganization() {
        Organization organization = newOrganization();
        User invitee = newUser();
        OrganizationInvitation invitation = inviteMember(organization, invitee, newUser(), T0);

        assertTrue(invitations.findByIdAndInvitedUserId(invitation.getId(), invitee.getId()).isPresent());
        assertFalse(invitations.findByIdAndInvitedUserId(invitation.getId(), newUser().getId()).isPresent());
        assertTrue(invitations.findByIdAndOrganizationId(invitation.getId(), organization.getId()).isPresent());
        assertFalse(invitations.findByIdAndOrganizationId(invitation.getId(), newOrganization().getId()).isPresent());
        assertFalse(invitations.findByIdAndInvitedUserId(UUID.randomUUID(), invitee.getId()).isPresent());
    }

    @Test
    void locksAnInvitationRowForUpdate() {
        OrganizationInvitation invitation = inviteMember(newOrganization(), newUser(), newUser(), T0);

        assertEquals(invitation.getId(), invitations.findByIdForUpdate(invitation.getId()).orElseThrow().getId());
        assertFalse(invitations.findByIdForUpdate(UUID.randomUUID()).isPresent());
    }

    @Test
    void locksAnInvitationOnlyThroughTheOrganizationItBelongsTo() {
        Organization orgA = newOrganization();
        Organization orgB = newOrganization();
        OrganizationInvitation invitation = inviteMember(orgA, newUser(), newUser(), T0);
        UUID id = invitation.getId();
        flushAndClear();

        OrganizationInvitation locked = invitations.findByIdAndOrganizationIdForUpdate(id, orgA.getId()).orElseThrow();
        assertEquals(id, locked.getId());
        assertEquals(LockModeType.PESSIMISTIC_WRITE, entityManager.getLockMode(locked));

        // Another organization's id, an unknown invitation and an unknown organization all find nothing.
        assertFalse(invitations.findByIdAndOrganizationIdForUpdate(id, orgB.getId()).isPresent());
        assertFalse(invitations.findByIdAndOrganizationIdForUpdate(UUID.randomUUID(), orgA.getId()).isPresent());
        assertFalse(invitations.findByIdAndOrganizationIdForUpdate(id, UUID.randomUUID()).isPresent());
    }

    @Test
    void liveInvitationsAreOnlyThoseStillPendingAndBeforeTheirExpiry() {
        User invitee = newUser();
        User other = newUser();
        User inviter = newUser();
        Organization orgA = newOrganization();
        Organization orgB = newOrganization();
        Organization orgC = newOrganization();

        OrganizationInvitation live = inviteMember(orgA, invitee, inviter, T0);
        inviteMember(orgB, invitee, inviter, T0.minus(Duration.ofDays(10)));       // stored PENDING, past expiry
        declined(orgC, invitee, inviter, T0, T0.plusSeconds(60));
        cancelled(orgC, invitee, inviter, T0.plusSeconds(3600), T0.plusSeconds(3660));
        OrganizationInvitation othersLive = inviteMember(orgA, other, inviter, T0);

        Instant now = T0.plus(Duration.ofDays(1));
        assertEquals(List.of(live.getId()),
                invitations.findLiveForInvitedUser(invitee.getId(), now).stream().map(OrganizationInvitation::getId).toList());
        assertEquals(List.of(othersLive.getId()),
                invitations.findLiveForInvitedUser(other.getId(), now).stream().map(OrganizationInvitation::getId).toList());

        // The expiry instant itself is already expired; one millisecond earlier it is still live.
        assertEquals(1, invitations.findLiveForInvitedUser(invitee.getId(), live.getExpiresAt().minusMillis(1)).size());
        assertEquals(0, invitations.findLiveForInvitedUser(invitee.getId(), live.getExpiresAt()).size());
        assertEquals(0, invitations.findLiveForInvitedUser(invitee.getId(), T0.plus(Duration.ofDays(8))).size());
    }

    @Test
    void countsLiveInvitationsPerOrganization() {
        User inviter = newUser();
        Organization orgA = newOrganization();
        Organization orgB = newOrganization();
        inviteMember(orgA, newUser(), inviter, T0);
        inviteMember(orgA, newUser(), inviter, T0.plusSeconds(60));
        inviteMember(orgA, newUser(), inviter, T0.minus(Duration.ofDays(10)));      // expired but stored PENDING
        declined(orgA, newUser(), inviter, T0, T0.plusSeconds(30));                  // closed
        inviteMember(orgB, newUser(), inviter, T0);                                  // other organization

        assertEquals(2, invitations.countLive(orgA.getId(), T0.plus(Duration.ofDays(1))));
        assertEquals(1, invitations.countLive(orgB.getId(), T0.plus(Duration.ofDays(1))));
        assertEquals(0, invitations.countLive(orgA.getId(), T0.plus(Duration.ofDays(8))));
    }

    @Test
    void findsTheStoredPendingInvitationEvenWhenItIsPastItsExpiry() {
        Organization organization = newOrganization();
        User invitee = newUser();
        OrganizationInvitation old = inviteMember(organization, invitee, newUser(), T0.minus(Duration.ofDays(10)));

        assertEquals(old.getId(), invitations.findByOrganizationIdAndInvitedUserIdAndStatus(
                organization.getId(), invitee.getId(), InvitationStatus.PENDING).orElseThrow().getId());
        assertFalse(invitations.findByOrganizationIdAndInvitedUserIdAndStatus(
                organization.getId(), invitee.getId(), InvitationStatus.DECLINED).isPresent());
        assertFalse(invitations.findByOrganizationIdAndInvitedUserIdAndStatus(
                organization.getId(), newUser().getId(), InvitationStatus.PENDING).isPresent());
    }

    @Test
    void listsAnOrganizationsInvitationsNewestFirst() {
        Organization organization = newOrganization();
        User inviter = newUser();
        OrganizationInvitation oldest = inviteMember(organization, newUser(), inviter, T0);
        OrganizationInvitation middle = inviteMember(organization, newUser(), inviter, T0.plusSeconds(60));
        OrganizationInvitation newest = inviteMember(organization, newUser(), inviter, T0.plusSeconds(120));
        inviteMember(newOrganization(), newUser(), inviter, T0.plusSeconds(180));  // another organization's

        assertEquals(List.of(newest.getId(), middle.getId(), oldest.getId()),
                invitations.findByOrganizationIdOrderByCreatedAtDesc(organization.getId()).stream()
                        .map(OrganizationInvitation::getId).toList());
    }

    @Test
    void findsTheLatestDeclinedInvitationForTheDeclineCooldown() {
        Organization organization = newOrganization();
        User invitee = newUser();
        User otherUser = newUser();
        User inviter = newUser();

        declined(organization, invitee, inviter, T0, T0.plus(Duration.ofMinutes(10)));
        OrganizationInvitation latestDeclined =
                declined(organization, invitee, inviter, T0.plus(Duration.ofHours(1)), T0.plus(Duration.ofHours(2)));
        cancelled(organization, invitee, inviter, T0.plus(Duration.ofHours(3)), T0.plus(Duration.ofHours(4)));
        declined(organization, otherUser, inviter, T0, T0.plus(Duration.ofHours(5)));

        OrganizationInvitation found = invitations.findLatestDeclined(organization.getId(), invitee.getId()).orElseThrow();

        assertEquals(latestDeclined.getId(), found.getId());
        assertEquals(T0.plus(Duration.ofHours(2)), found.getClosedAt());
        assertFalse(invitations.findLatestDeclined(organization.getId(), newUser().getId()).isPresent());
        assertNotNull(invitations.findLatestDeclined(organization.getId(), otherUser.getId()).orElse(null));
    }
}
