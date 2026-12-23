package com.hotelmanagement.invitation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
 * What happens when an invitation request has to WAIT for the organization's row lock. Real concurrent
 * transactions, so this class is NOT @Transactional and its fixtures are committed (and deleted again).
 *
 * <p>Deterministic, not timing-based: transaction A takes the organization lock; the request under test starts
 * in another thread; the test polls PostgreSQL until that request is really blocked on a lock; only then does A
 * change the data (with plain SQL, so nothing is audited) and commit. Every scenario ends in a REFUSAL, which
 * writes no audit event, so nothing is left behind that cannot be deleted (audit rows are append-only).
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest
@Import(InvitationServiceIntegrationTest.TestBeans.class)
class InvitationServiceLockWaitIntegrationTest {

    @Autowired InvitationService service;
    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired OrganizationMembershipRepository memberships;
    @Autowired FakeEmailSender sender;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;

    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final List<User> createdUsers = new ArrayList<>();
    private Organization org;
    private User owner;
    private User admin;
    private User invitee;

    @BeforeEach
    void committedFixtures() {
        sender.clear();
        org = organizations.saveAndFlush(new Organization("Lock Wait Org " + UUID.randomUUID()));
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
            // Only when nothing references them (audit rows are append-only and point at these rows).
            jdbc.update("delete from organization_invitations where organization_id = ?", org.getId());
            jdbc.update("delete from organization_memberships where organization_id = ?", org.getId());
            jdbc.update("delete from organizations where id = ?", org.getId());
            for (User user : createdUsers) {
                jdbc.update("delete from users where id = ?", user.getId());
            }
        }
        sender.clear();
        assertEquals(0, audited, "these scenarios must not write audit events (they could not be deleted)");
    }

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

    private void waitUntilAnotherSessionIsBlockedOnALock() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where datname = current_database() "
                            + "and wait_event_type = 'Lock' and pid <> pg_backend_pid()", Integer.class);
            if (blocked != null && blocked > 0) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("The request never blocked on the organization's row lock");
    }

    /**
     * A holds the organization lock; {@code request} starts and blocks on it; {@code whileHolding} changes data in
     * A's transaction; A commits; the request's outcome (null if it succeeded) is returned.
     */
    private Throwable requestWhileAnotherTransactionHoldsTheOrganizationLock(Runnable request, Runnable whileHolding) throws Exception {
        TransactionTemplate holder = new TransactionTemplate(transactionManager);
        Future<Throwable> waiting = holder.execute(status -> {
            organizations.findByIdForUpdate(org.getId());
            Future<Throwable> running = inAnotherThread(request);
            try {
                waitUntilAnotherSessionIsBlockedOnALock();
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
            whileHolding.run();
            return running;
        });
        return waiting.get(30, TimeUnit.SECONDS);
    }

    private void insertInvitation(UUID invitee, String email, String status, boolean closed, UUID cancelledBy) {
        jdbc.update("insert into organization_invitations (id, organization_id, invited_user_id, invited_email, role, status, "
                + "invited_by_user_id, created_at, last_sent_at, send_count, expires_at, closed_at, cancelled_by_user_id, updated_at) "
                + "values (?, ?, ?, ?, 'ORGANIZATION_MEMBER', ?, ?, now() - interval '2 hours', now() - interval '2 hours', 1, "
                + "now() + interval '7 days', " + (closed ? "now()" : "null") + ", ?, now())",
                UUID.randomUUID(), org.getId(), invitee, email, status, owner.getId(), cancelledBy);
    }

    private int invitationCountFor(UUID userId) {
        return jdbc.queryForObject("select count(*) from organization_invitations where invited_user_id = ?", Integer.class, userId);
    }

    @Test
    void aSecondInviterWhoWaitedForTheLockSeesTheInvitationTheFirstOneCommitted() throws Exception {
        Throwable outcome = requestWhileAnotherTransactionHoldsTheOrganizationLock(
                () -> service.create(admin.getId(), org.getId(), invitee.getEmail(), OrganizationRole.ORGANIZATION_MEMBER),
                () -> insertInvitation(invitee.getId(), invitee.getEmail(), "PENDING", false, null));

        assertInstanceOf(InvitationAlreadyPendingException.class, outcome);
        assertEquals(1, invitationCountFor(invitee.getId()));
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void theFiftiethSlotCannotBeTakenTwiceBecauseTheLimitIsCheckedAfterTheLock() throws Exception {
        for (int i = 0; i < 49; i++) {
            User filler = verifiedUser("Filler " + i);
            insertInvitation(filler.getId(), filler.getEmail(), "PENDING", false, null);
        }
        User rival = verifiedUser("Rival Invitee");

        // A takes the 50th slot (for the rival) while the request for 'invitee' waits; the request then sees 50.
        Throwable outcome = requestWhileAnotherTransactionHoldsTheOrganizationLock(
                () -> service.create(owner.getId(), org.getId(), invitee.getEmail(), OrganizationRole.ORGANIZATION_MEMBER),
                () -> insertInvitation(rival.getId(), rival.getEmail(), "PENDING", false, null));

        assertInstanceOf(InvitationLimitReachedException.class, outcome);
        assertEquals(0, invitationCountFor(invitee.getId()));
        assertEquals(1, invitationCountFor(rival.getId()));
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void anAdminWhoLosesTheirRoleWhileWaitingIsRefusedAfterTheLock() throws Exception {
        Throwable outcome = requestWhileAnotherTransactionHoldsTheOrganizationLock(
                () -> service.create(admin.getId(), org.getId(), invitee.getEmail(), OrganizationRole.ORGANIZATION_MEMBER),
                () -> jdbc.update("update organization_memberships set status = 'INACTIVE' where user_id = ? and organization_id = ?",
                        admin.getId(), org.getId()));

        ResponseStatusException refused = assertInstanceOf(ResponseStatusException.class, outcome);
        assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
        assertEquals(0, invitationCountFor(invitee.getId()));
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void anAdminDemotedToMemberWhileWaitingIsRefusedAfterTheLock() throws Exception {
        Throwable outcome = requestWhileAnotherTransactionHoldsTheOrganizationLock(
                () -> service.create(admin.getId(), org.getId(), invitee.getEmail(), OrganizationRole.ORGANIZATION_MEMBER),
                () -> jdbc.update("update organization_memberships set role = 'ORGANIZATION_MEMBER' where user_id = ? and organization_id = ?",
                        admin.getId(), org.getId()));

        ResponseStatusException refused = assertInstanceOf(ResponseStatusException.class, outcome);
        assertEquals(HttpStatus.FORBIDDEN, refused.getStatusCode());
        assertEquals(0, invitationCountFor(invitee.getId()));
    }

    @Test
    void aResendThatWaitedWhileTheInvitationWasCancelledChangesNothingAndSendsNothing() throws Exception {
        UUID invitationId = UUID.randomUUID();
        jdbc.update("insert into organization_invitations (id, organization_id, invited_user_id, invited_email, role, status, "
                + "invited_by_user_id, created_at, last_sent_at, send_count, expires_at, updated_at) "
                + "values (?, ?, ?, ?, 'ORGANIZATION_MEMBER', 'PENDING', ?, now() - interval '3 hours', now() - interval '3 hours', 1, "
                + "now() + interval '7 days', now())",
                invitationId, org.getId(), invitee.getId(), invitee.getEmail(), owner.getId());

        Throwable outcome = requestWhileAnotherTransactionHoldsTheOrganizationLock(
                () -> service.resend(owner.getId(), org.getId(), invitationId),
                () -> jdbc.update("update organization_invitations set status = 'CANCELLED', closed_at = now(), "
                        + "cancelled_by_user_id = ? where id = ?", owner.getId(), invitationId));

        assertInstanceOf(InvitationNotPendingException.class, outcome);
        assertEquals(1, jdbc.queryForObject("select send_count from organization_invitations where id = ?", Integer.class, invitationId));
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void aCancelThatWaitedWhileTheInvitationWasDeclinedDoesNotOverwriteTheDecline() throws Exception {
        UUID invitationId = UUID.randomUUID();
        jdbc.update("insert into organization_invitations (id, organization_id, invited_user_id, invited_email, role, status, "
                + "invited_by_user_id, created_at, last_sent_at, send_count, expires_at, updated_at) "
                + "values (?, ?, ?, ?, 'ORGANIZATION_MEMBER', 'PENDING', ?, now() - interval '3 hours', now() - interval '3 hours', 1, "
                + "now() + interval '7 days', now())",
                invitationId, org.getId(), invitee.getId(), invitee.getEmail(), owner.getId());

        Throwable outcome = requestWhileAnotherTransactionHoldsTheOrganizationLock(
                () -> service.cancel(owner.getId(), org.getId(), invitationId),
                () -> jdbc.update("update organization_invitations set status = 'DECLINED', closed_at = now() where id = ?", invitationId));

        assertInstanceOf(InvitationNotPendingException.class, outcome);
        assertEquals("DECLINED", jdbc.queryForObject("select status from organization_invitations where id = ?", String.class, invitationId));
        assertEquals(0, jdbc.queryForObject("select count(*) from organization_invitations where id = ? and cancelled_by_user_id is not null",
                Integer.class, invitationId));
    }
}
