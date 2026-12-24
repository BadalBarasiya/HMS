package com.hotelmanagement.invitation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.organization.MembershipStatus;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationMembership;
import com.hotelmanagement.organization.OrganizationMembershipRepository;
import com.hotelmanagement.organization.OrganizationMembershipService;
import com.hotelmanagement.organization.OrganizationRepository;
import com.hotelmanagement.organization.OrganizationRole;
import com.hotelmanagement.testsupport.FakeEmailSender;
import com.hotelmanagement.testsupport.RequireTestDatabase;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Accept and decline when requests have to WAIT for the organization's row lock, and when they race each other.
 * Real concurrent transactions, so this class is NOT @Transactional: its fixtures are committed, and so is
 * everything the service commits. That is the point of several tests here: they prove that an expiry marker and a
 * system cancellation are COMMITTED even though the request ends in an exception.
 *
 * <p>Deterministic, not timing-based: transaction A takes the organization lock; the requests under test start in
 * other threads; the test polls PostgreSQL until every one of them is really blocked on a lock; only then does A
 * change data (plain SQL, so nothing is audited by A) and commit.
 *
 * <p>Clean-up: audit rows are append-only and reference users and organizations, so when a scenario wrote audit
 * events its fixtures cannot be deleted and are left behind in the TEST database. Every name and email carries a
 * random UUID, so repeated runs never collide.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest
@Import(InvitationServiceIntegrationTest.TestBeans.class)
class InvitationDecisionLockWaitIntegrationTest {

    @Autowired InvitationService service;
    @Autowired OrganizationMembershipService membershipService;
    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired OrganizationMembershipRepository memberships;
    @Autowired FakeEmailSender sender;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;

    private ExecutorService pool;
    private final List<User> createdUsers = new ArrayList<>();
    private Organization org;
    private User owner;
    private User admin;
    private User invitee;

    @BeforeEach
    void committedFixtures() {
        pool = Executors.newFixedThreadPool(4);
        sender.clear();
        org = organizations.saveAndFlush(new Organization("Decision Lock Wait Org " + UUID.randomUUID()));
        owner = verifiedUser("Olivia Owner");
        admin = verifiedUser("Adam Admin");
        invitee = verifiedUser("Ivy Invitee");
        memberships.saveAndFlush(new OrganizationMembership(owner, org, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE));
        memberships.saveAndFlush(new OrganizationMembership(admin, org, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE));
    }

    @AfterEach
    void cleanUp() {
        pool.shutdownNow();
        Integer audited = jdbc.queryForObject("select count(*) from audit_events where organization_id = ?", Integer.class, org.getId());
        if (audited != null && audited == 0) {
            jdbc.update("delete from organization_invitations where organization_id = ?", org.getId());
            jdbc.update("delete from organization_memberships where organization_id = ?", org.getId());
            jdbc.update("delete from organizations where id = ?", org.getId());
            for (User user : createdUsers) {
                jdbc.update("delete from users where id = ?", user.getId());
            }
        }
        sender.clear();
    }

    // ---- helpers ----

    private User verifiedUser(String name) {
        User user = users.saveAndFlush(new User(name, UUID.randomUUID() + "@example.com", "test-placeholder"));
        user.markEmailVerified(Instant.now());
        user = users.saveAndFlush(user);
        createdUsers.add(user);
        return user;
    }

    private Future<Throwable> inAnotherThread(Runnable action) {
        Callable<Throwable> job = () -> {
            try {
                action.run();
                return null;
            } catch (Throwable failure) {
                return failure;
            }
        };
        return pool.submit(job);
    }

    private void waitUntilBlockedOnALock(int sessions) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where datname = current_database() "
                            + "and wait_event_type = 'Lock' and pid <> pg_backend_pid()", Integer.class);
            if (blocked != null && blocked >= sessions) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError(sessions + " request(s) never blocked on the organization's row lock");
    }

    /**
     * A holds the organization lock; every request starts and blocks on it; {@code whileHolding} changes data in
     * A's transaction; A commits; the requests then run one after another. Returns each request's outcome in
     * order (null if it succeeded). A deadlock would show up as a timeout here.
     */
    private List<Throwable> requestsWhileAnotherTransactionHoldsTheOrganizationLock(List<Runnable> requests, Runnable whileHolding)
            throws Exception {
        TransactionTemplate holder = new TransactionTemplate(transactionManager);
        List<Future<Throwable>> running = holder.execute(status -> {
            organizations.findByIdForUpdate(org.getId());
            List<Future<Throwable>> futures = new ArrayList<>();
            for (Runnable request : requests) {
                futures.add(inAnotherThread(request));
            }
            try {
                waitUntilBlockedOnALock(requests.size());
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
            whileHolding.run();
            return futures;
        });
        List<Throwable> outcomes = new ArrayList<>();
        for (Future<Throwable> future : running) {
            outcomes.add(future.get(30, TimeUnit.SECONDS));
        }
        return outcomes;
    }

    private Throwable oneRequest(Runnable request, Runnable whileHolding) throws Exception {
        return requestsWhileAnotherTransactionHoldsTheOrganizationLock(List.of(request), whileHolding).get(0);
    }

    private static final Runnable NOTHING = () -> { };

    private UUID insertPending(User invited, User inviter, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into organization_invitations (id, organization_id, invited_user_id, invited_email, role, status, "
                + "invited_by_user_id, created_at, last_sent_at, send_count, expires_at, updated_at) "
                + "values (?, ?, ?, ?, ?, 'PENDING', ?, now() - interval '2 hours', now() - interval '2 hours', 1, "
                + "now() + interval '7 days', now())",
                id, org.getId(), invited.getId(), invited.getEmail(), role, inviter.getId());
        return id;
    }

    private UUID pendingMember() {
        return insertPending(invitee, admin, "ORGANIZATION_MEMBER");
    }

    private String statusOf(UUID invitationId) {
        return jdbc.queryForObject("select status from organization_invitations where id = ?", String.class, invitationId);
    }

    private Map<String, Object> row(UUID invitationId) {
        return jdbc.queryForMap("select * from organization_invitations where id = ?", invitationId);
    }

    private int membershipCount(User user) {
        return jdbc.queryForObject("select count(*) from organization_memberships where user_id = ? and organization_id = ?",
                Integer.class, user.getId(), org.getId());
    }

    private int activeMembershipCount(User user) {
        return jdbc.queryForObject("select count(*) from organization_memberships where user_id = ? and organization_id = ? "
                + "and status = 'ACTIVE'", Integer.class, user.getId(), org.getId());
    }

    private int auditCount(String action, UUID subjectId) {
        return jdbc.queryForObject("select count(*) from audit_events where action = ? and subject_id = ?",
                Integer.class, action, subjectId);
    }

    private int auditCountForOrganization() {
        return jdbc.queryForObject("select count(*) from audit_events where organization_id = ?", Integer.class, org.getId());
    }

    private void assertAcceptedExactlyWhenAMembershipExists(UUID invitationId) {
        String status = statusOf(invitationId);
        if (status.equals("ACCEPTED")) {
            assertEquals(1, activeMembershipCount(invitee));
            assertNotNull(row(invitationId).get("membership_id"));
            assertEquals(1, auditCount("INVITATION_ACCEPTED", invitationId));
        } else {
            assertEquals(0, membershipCount(invitee), "no membership may exist for a invitation that was not accepted: " + status);
            assertNull(row(invitationId).get("membership_id"));
            assertEquals(0, auditCount("INVITATION_ACCEPTED", invitationId));
        }
    }

    private static int succeeded(List<Throwable> outcomes) {
        return (int) outcomes.stream().filter(outcome -> outcome == null).count();
    }

    // =========================================================================================== waiting, then re-checked

    @Test
    void anAcceptThatWaitedWhileTheInvitationWasCancelledCreatesNoMembership() throws Exception {
        UUID invitationId = pendingMember();

        Throwable outcome = oneRequest(() -> service.accept(invitee.getId(), invitationId),
                () -> jdbc.update("update organization_invitations set status = 'CANCELLED', closed_at = now(), "
                        + "cancelled_by_user_id = ? where id = ?", owner.getId(), invitationId));

        assertInstanceOf(InvitationNotPendingException.class, outcome);
        assertEquals("CANCELLED", statusOf(invitationId));
        assertEquals(0, membershipCount(invitee));
        assertEquals(0, auditCountForOrganization());
    }

    @Test
    void aDeclineThatWaitedWhileTheInvitationWasCancelledDoesNotOverwriteTheCancellation() throws Exception {
        UUID invitationId = pendingMember();

        Throwable outcome = oneRequest(() -> service.decline(invitee.getId(), invitationId),
                () -> jdbc.update("update organization_invitations set status = 'CANCELLED', closed_at = now(), "
                        + "cancelled_by_user_id = ? where id = ?", owner.getId(), invitationId));

        assertInstanceOf(InvitationNotPendingException.class, outcome);
        assertEquals("CANCELLED", statusOf(invitationId));
        assertEquals(0, auditCountForOrganization());
    }

    @Test
    void aSystemCancellationForALostInviterIsReallyCommittedEvenThoughTheRequestEndsInAnError() throws Exception {
        UUID invitationId = pendingMember();

        Throwable outcome = oneRequest(() -> service.accept(invitee.getId(), invitationId),
                () -> jdbc.update("update organization_memberships set status = 'INACTIVE' where user_id = ? and organization_id = ?",
                        admin.getId(), org.getId()));

        assertInstanceOf(InviterNoLongerAuthorizedException.class, outcome);
        Map<String, Object> stored = row(invitationId);
        assertEquals("CANCELLED", stored.get("status"));
        assertNull(stored.get("cancelled_by_user_id"));
        assertNotNull(stored.get("closed_at"));
        assertEquals(0, membershipCount(invitee));
        assertEquals(1, auditCount("INVITATION_CANCELLED", invitationId));
        assertEquals(0, auditCount("INVITATION_ACCEPTED", invitationId));
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void anInviterDemotedWhileTheAcceptWaitedIsRecheckedAfterTheLock() throws Exception {
        UUID invitationId = insertPending(invitee, owner, "ORGANIZATION_ADMIN");

        Throwable outcome = oneRequest(() -> service.accept(invitee.getId(), invitationId),
                () -> jdbc.update("update organization_memberships set role = 'ORGANIZATION_ADMIN' where user_id = ? and organization_id = ?",
                        owner.getId(), org.getId()));

        assertInstanceOf(InviterNoLongerAuthorizedException.class, outcome);
        assertEquals("CANCELLED", statusOf(invitationId));
        assertEquals(0, membershipCount(invitee));
    }

    @Test
    void anExpiryMarkerIsReallyCommittedEvenThoughTheRequestEndsInAnError() throws Exception {
        UUID invitationId = pendingMember();

        Throwable outcome = oneRequest(() -> service.accept(invitee.getId(), invitationId),
                () -> jdbc.update("update organization_invitations set created_at = now() - interval '9 days', "
                        + "last_sent_at = now() - interval '8 days', expires_at = now() - interval '1 day' where id = ?", invitationId));

        assertInstanceOf(InvitationExpiredException.class, outcome);
        assertEquals("EXPIRED", statusOf(invitationId));
        assertNull(row(invitationId).get("closed_at"));
        assertEquals(0, membershipCount(invitee));
        assertEquals(1, auditCount("INVITATION_EXPIRED", invitationId));
    }

    @Test
    void aDeclineThatFindsTheInvitationExpiredAfterWaitingCommitsTheExpiryMarker() throws Exception {
        UUID invitationId = pendingMember();

        Throwable outcome = oneRequest(() -> service.decline(invitee.getId(), invitationId),
                () -> jdbc.update("update organization_invitations set created_at = now() - interval '9 days', "
                        + "last_sent_at = now() - interval '8 days', expires_at = now() - interval '1 day' where id = ?", invitationId));

        assertInstanceOf(InvitationExpiredException.class, outcome);
        assertEquals("EXPIRED", statusOf(invitationId));
        assertEquals(1, auditCount("INVITATION_EXPIRED", invitationId));
    }

    @Test
    void anAcceptThatWaitedWhileTheUserWasAddedDirectlyCancelsTheInvitationAndLeavesTheMembershipAlone() throws Exception {
        UUID invitationId = insertPending(invitee, owner, "ORGANIZATION_ADMIN");

        Throwable outcome = oneRequest(() -> service.accept(invitee.getId(), invitationId),
                () -> jdbc.update("insert into organization_memberships (id, user_id, organization_id, role, status, created_at, updated_at) "
                        + "values (?, ?, ?, 'ORGANIZATION_MEMBER', 'ACTIVE', now(), now())",
                        UUID.randomUUID(), invitee.getId(), org.getId()));

        assertInstanceOf(AlreadyMemberException.class, outcome);
        Map<String, Object> stored = row(invitationId);
        assertEquals("CANCELLED", stored.get("status"));
        assertNull(stored.get("cancelled_by_user_id"));
        assertEquals(1, membershipCount(invitee));
        assertEquals("ORGANIZATION_MEMBER", jdbc.queryForObject(
                "select role from organization_memberships where user_id = ? and organization_id = ?",
                String.class, invitee.getId(), org.getId()), "the existing membership keeps its role");
    }

    @Test
    void anAcceptThatWaitedWhileTheMembershipWasSuspendedChangesNothingAndLeavesTheInvitationPending() throws Exception {
        UUID invitationId = pendingMember();

        Throwable outcome = oneRequest(() -> service.accept(invitee.getId(), invitationId),
                () -> jdbc.update("insert into organization_memberships (id, user_id, organization_id, role, status, created_at, updated_at) "
                        + "values (?, ?, ?, 'ORGANIZATION_MEMBER', 'SUSPENDED', now(), now())",
                        UUID.randomUUID(), invitee.getId(), org.getId()));

        assertInstanceOf(MembershipSuspendedException.class, outcome);
        assertEquals("PENDING", statusOf(invitationId));
        assertNull(row(invitationId).get("closed_at"));
        assertEquals("SUSPENDED", jdbc.queryForObject(
                "select status from organization_memberships where user_id = ? and organization_id = ?",
                String.class, invitee.getId(), org.getId()));
        assertEquals(0, auditCountForOrganization());
    }

    @Test
    void anAcceptThatWaitedWhileTheUsersEmailChangedIsNotFoundAndChangesNothing() throws Exception {
        UUID invitationId = pendingMember();

        Throwable outcome = oneRequest(() -> service.accept(invitee.getId(), invitationId),
                () -> jdbc.update("update users set email = ? where id = ?", "moved-" + UUID.randomUUID() + "@example.com", invitee.getId()));

        ResponseStatusException refused = assertInstanceOf(ResponseStatusException.class, outcome);
        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertEquals("PENDING", statusOf(invitationId));
        assertEquals(0, membershipCount(invitee));
        assertEquals(0, auditCountForOrganization());
    }

    @Test
    void anAcceptThatWaitedWhileTheUserWasDeactivatedIsNotFound() throws Exception {
        UUID invitationId = pendingMember();

        Throwable outcome = oneRequest(() -> service.accept(invitee.getId(), invitationId),
                () -> jdbc.update("update users set active = false where id = ?", invitee.getId()));

        ResponseStatusException refused = assertInstanceOf(ResponseStatusException.class, outcome);
        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertEquals("PENDING", statusOf(invitationId));
    }

    @Test
    void anAcceptThatWaitedWhileTheEmailWasUnverifiedIsRefused() throws Exception {
        UUID invitationId = pendingMember();

        Throwable outcome = oneRequest(() -> service.accept(invitee.getId(), invitationId),
                () -> jdbc.update("update users set email_verified = false where id = ?", invitee.getId()));

        assertInstanceOf(com.hotelmanagement.auth.verification.EmailNotVerifiedException.class, outcome);
        assertEquals("PENDING", statusOf(invitationId));
        assertEquals(0, membershipCount(invitee));
    }

    // =========================================================================================== races

    @Test
    void twoSimultaneousAcceptsCreateExactlyOneMembership() throws Exception {
        UUID invitationId = pendingMember();

        List<Throwable> outcomes = requestsWhileAnotherTransactionHoldsTheOrganizationLock(List.of(
                () -> service.accept(invitee.getId(), invitationId),
                () -> service.accept(invitee.getId(), invitationId)), NOTHING);

        assertEquals(1, succeeded(outcomes), outcomes.toString());
        assertTrue(outcomes.stream().anyMatch(outcome -> outcome instanceof InvitationNotPendingException), outcomes.toString());
        assertEquals("ACCEPTED", statusOf(invitationId));
        assertAcceptedExactlyWhenAMembershipExists(invitationId);
        assertEquals(1, membershipCount(invitee));
    }

    @Test
    void anAcceptAndADeclineRacingEndInExactlyOneConsistentState() throws Exception {
        UUID invitationId = pendingMember();

        List<Throwable> outcomes = requestsWhileAnotherTransactionHoldsTheOrganizationLock(List.of(
                () -> service.accept(invitee.getId(), invitationId),
                () -> service.decline(invitee.getId(), invitationId)), NOTHING);

        assertEquals(1, succeeded(outcomes), outcomes.toString());
        assertTrue(outcomes.stream().anyMatch(outcome -> outcome instanceof InvitationNotPendingException), outcomes.toString());
        assertTrue(List.of("ACCEPTED", "DECLINED").contains(statusOf(invitationId)));
        assertAcceptedExactlyWhenAMembershipExists(invitationId);
    }

    @Test
    void anAcceptAndAManagersCancelRacingEndInExactlyOneConsistentState() throws Exception {
        UUID invitationId = pendingMember();

        List<Throwable> outcomes = requestsWhileAnotherTransactionHoldsTheOrganizationLock(List.of(
                () -> service.accept(invitee.getId(), invitationId),
                () -> service.cancel(owner.getId(), org.getId(), invitationId)), NOTHING);

        assertEquals(1, succeeded(outcomes), outcomes.toString());
        assertTrue(outcomes.stream().anyMatch(outcome -> outcome instanceof InvitationNotPendingException), outcomes.toString());
        assertTrue(List.of("ACCEPTED", "CANCELLED").contains(statusOf(invitationId)));
        assertAcceptedExactlyWhenAMembershipExists(invitationId);
    }

    @Test
    void anAcceptAndAResendRacingAlwaysEndAccepted() throws Exception {
        UUID invitationId = pendingMember();

        List<Throwable> outcomes = requestsWhileAnotherTransactionHoldsTheOrganizationLock(List.of(
                () -> service.accept(invitee.getId(), invitationId),
                () -> service.resend(owner.getId(), org.getId(), invitationId)), NOTHING);

        assertNull(outcomes.get(0), "the accept succeeds whether the resend ran before or after it");
        Throwable resend = outcomes.get(1);
        assertTrue(resend == null || resend instanceof InvitationNotPendingException, String.valueOf(resend));
        assertEquals("ACCEPTED", statusOf(invitationId));
        assertAcceptedExactlyWhenAMembershipExists(invitationId);
    }

    @Test
    void anAcceptAndADirectMembershipAddRacingEndWithExactlyOneActiveMembership() throws Exception {
        UUID invitationId = insertPending(invitee, owner, "ORGANIZATION_MEMBER");

        List<Throwable> outcomes = requestsWhileAnotherTransactionHoldsTheOrganizationLock(List.of(
                () -> service.accept(invitee.getId(), invitationId),
                () -> membershipService.add(owner.getId(), org.getId(), invitee.getEmail(), OrganizationRole.ORGANIZATION_MEMBER)),
                NOTHING);

        assertEquals(1, succeeded(outcomes), outcomes.toString());
        assertEquals(1, membershipCount(invitee));
        assertEquals(1, activeMembershipCount(invitee));
        if (outcomes.get(0) == null) {
            ResponseStatusException conflict = assertInstanceOf(ResponseStatusException.class, outcomes.get(1));
            assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
            assertEquals("ACCEPTED", statusOf(invitationId));
        } else {
            assertInstanceOf(AlreadyMemberException.class, outcomes.get(0));
            assertEquals("CANCELLED", statusOf(invitationId));
        }
    }

    @Test
    void everyKindOfRequestRacingOnOneInvitationFinishesWithoutADeadlockAndInOneFinalState() throws Exception {
        UUID invitationId = pendingMember();

        List<Throwable> outcomes = requestsWhileAnotherTransactionHoldsTheOrganizationLock(List.of(
                () -> service.accept(invitee.getId(), invitationId),
                () -> service.decline(invitee.getId(), invitationId),
                () -> service.cancel(owner.getId(), org.getId(), invitationId),
                () -> service.resend(owner.getId(), org.getId(), invitationId)), NOTHING);

        String finalStatus = statusOf(invitationId);
        assertTrue(List.of("ACCEPTED", "DECLINED", "CANCELLED").contains(finalStatus), finalStatus);
        assertTrue(succeeded(outcomes) >= 1, outcomes.toString());
        for (Throwable outcome : outcomes) {
            assertTrue(outcome == null || outcome instanceof InvitationNotPendingException, String.valueOf(outcome));
        }
        assertAcceptedExactlyWhenAMembershipExists(invitationId);
    }
}
