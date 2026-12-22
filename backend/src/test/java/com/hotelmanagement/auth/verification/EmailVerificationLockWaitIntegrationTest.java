package com.hotelmanagement.auth.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.testsupport.FakeEmailSender;
import com.hotelmanagement.testsupport.RequireTestDatabase;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What happens when a request has to WAIT for another transaction's lock. Two real database transactions on two
 * connections, so this test is NOT @Transactional and commits.
 *
 * <p>It is deterministic, not timing-based: transaction A takes the user's row lock; request B is started in
 * another thread; the test polls PostgreSQL (pg_stat_activity) until B is really blocked on a lock; only then does
 * A change the data and commit. The only sleeps are server-side pg_sleep calls that guarantee a MINIMUM amount of
 * real time has passed; nothing relies on something happening quickly.
 *
 * <p>Test data is created with unique emails and deleted again at the end. Neither scenario writes an audit event
 * (audit rows could not be deleted), so nothing is left behind.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest
@Import(EmailVerificationIntegrationTest.TestBeans.class)
class EmailVerificationLockWaitIntegrationTest {

    @Autowired EmailVerificationService service;
    @Autowired UserRepository users;
    @Autowired EmailVerificationTokenRepository tokens;
    @Autowired FakeEmailSender sender;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;

    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private User user;

    @BeforeEach
    void createCommittedUser() {
        sender.clear();
        user = users.saveAndFlush(new User("Lock Wait", UUID.randomUUID() + "@example.com", "test-placeholder"));
    }

    @AfterEach
    void cleanUp() {
        pool.shutdownNow();
        jdbc.update("delete from email_verification_tokens where user_id = ?", user.getId());
        jdbc.update("delete from users where id = ?", user.getId());
        sender.clear();
    }

    /** Runs {@code action} in its own thread, so it can block on a lock while this thread keeps going. */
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

    /** Waits until some other database session is blocked waiting for a lock. Event-driven, not a timing guess. */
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
        throw new AssertionError("The second request never blocked on the user's row lock");
    }

    @Test
    void aTokenThatExpiresWhileTheRequestWaitsForTheLockIsRefused() throws Exception {
        String raw = "lock-wait-" + UUID.randomUUID();
        tokens.saveAndFlush(EmailVerificationToken.issue(user, SecureTokens.sha256Hex(raw), Instant.now()));
        TransactionTemplate holder = new TransactionTemplate(transactionManager);

        Future<Throwable> waiting = holder.execute(status -> {
            users.findByIdForUpdate(user.getId());                         // A holds the user's row lock
            Future<Throwable> verifying = inAnotherThread(() -> service.verify(raw));   // B starts, valid token
            try {
                waitUntilAnotherSessionIsBlockedOnALock();                  // B read the token and is now waiting
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
            // Expiry is 300 ms after "now", which is later than B's transaction start. Then A keeps the lock for at
            // least 500 ms more. When B gets the lock, the wall clock is past the expiry, although B's transaction
            // began BEFORE it. A transaction-start time would still call the token valid; the wall clock does not.
            jdbc.update("update email_verification_tokens set created_at = created_at - interval '1 hour', "
                    + "expires_at = clock_timestamp() + interval '300 milliseconds' where user_id = ?", user.getId());
            jdbc.execute("select pg_sleep(0.5)");
            return verifying;
        });

        Throwable outcome = waiting.get(30, TimeUnit.SECONDS);

        assertInstanceOf(InvalidVerificationTokenException.class, outcome,
                "B must be refused: the token expired while B waited for the lock");
        assertFalse(users.findById(user.getId()).orElseThrow().isEmailVerified());
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from email_verification_tokens where user_id = ? and used_at is not null",
                Integer.class, user.getId()), "an expired token must not be marked as used");
    }

    @Test
    void theResendLimitIsCheckedAfterTheLockSoAWaitingRequestSeesTheNewestEmail() throws Exception {
        TransactionTemplate holder = new TransactionTemplate(transactionManager);

        Future<Throwable> waiting = holder.execute(status -> {
            users.findByIdForUpdate(user.getId());                         // A holds the user's row lock
            Future<Throwable> requesting = inAnotherThread(() -> service.requestVerification(user.getId()));
            try {
                waitUntilAnotherSessionIsBlockedOnALock();                  // B had no token to see when it started
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
            // While B waits, A "sends an email": a token created right now, stamped by the database clock.
            jdbc.update("insert into email_verification_tokens (id, user_id, email, token_hash, created_at, expires_at) "
                            + "values (?, ?, ?, ?, clock_timestamp(), clock_timestamp() + interval '24 hours')",
                    UUID.randomUUID(), user.getId(), user.getEmail(), SecureTokens.sha256Hex("sent-by-a-" + UUID.randomUUID()));
            return requesting;
        });

        Throwable outcome = waiting.get(30, TimeUnit.SECONDS);

        RateLimitExceededException refused = assertInstanceOf(RateLimitExceededException.class, outcome,
                "B must see A's email once it has the lock, and be rate limited");
        assertTrue(refused.getRetryAfter().compareTo(Duration.ZERO) > 0);
        assertTrue(refused.getRetryAfter().compareTo(Duration.ofHours(1)) <= 0);
        assertTrue(sender.sent().isEmpty(), "no second email may be sent");
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from email_verification_tokens where user_id = ?", Integer.class, user.getId()));
    }
}
