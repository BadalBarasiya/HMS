package com.hotelmanagement.auth.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditEventRepository;
import com.hotelmanagement.audit.AuditSubjectType;
import com.hotelmanagement.common.DatabaseTime;
import com.hotelmanagement.email.EmailDeliveryUnavailableException;
import com.hotelmanagement.email.EmailSendException;
import com.hotelmanagement.email.UnavailableEmailSender;
import com.hotelmanagement.email.EmailSender;
import com.hotelmanagement.testsupport.FakeEmailSender;
import com.hotelmanagement.testsupport.RequireTestDatabase;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

/**
 * The real service, repositories and PostgreSQL, with a fake mail sender. Guarded to hotel_management_test and
 * rolled back after every test (the service's own transactions join the test's).
 *
 * <p>Time is the DATABASE's wall clock (clock_timestamp()), exactly as in production. These tests never wait for
 * real time to pass and never race the clock: they "age" a user's tokens by shifting created_at and expires_at
 * back in SQL, which is what the passing of time looks like to the database, and they assert ranges and ordering
 * that hold however slow the machine is. Lock-wait behavior is covered by EmailVerificationLockWaitIntegrationTest.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest
@Import(EmailVerificationIntegrationTest.TestBeans.class)
@Transactional
class EmailVerificationIntegrationTest {

    @TestConfiguration
    static class TestBeans {
        @Bean @Primary FakeEmailSender fakeEmailSender() { return new FakeEmailSender(); }
    }

    @Autowired EmailVerificationService service;
    @Autowired UserRepository users;
    @Autowired EmailVerificationTokenRepository tokens;
    @Autowired AuditEventRepository audits;
    @Autowired EmailSender emailSender;
    @Autowired JdbcTemplate jdbc;
    @Autowired DatabaseTime databaseTime;
    @Autowired PlatformTransactionManager transactionManager;
    @PersistenceContext EntityManager entityManager;

    private FakeEmailSender sender;

    @BeforeEach
    void reset() {
        sender = (FakeEmailSender) emailSender;
        sender.clear();
    }

    private User newUser() {
        return users.saveAndFlush(new User("Test User", UUID.randomUUID() + "@example.com", "test-placeholder"));
    }

    /** Makes the user's existing tokens look {@code elapsed} older: created and expiring that much earlier. */
    private void age(UUID userId, Duration elapsed) {
        entityManager.flush();
        jdbc.update("update email_verification_tokens set created_at = created_at - make_interval(secs => ?), "
                + "expires_at = expires_at - make_interval(secs => ?) where user_id = ?",
                elapsed.toMillis() / 1000.0, elapsed.toMillis() / 1000.0, userId);
        entityManager.clear();
    }

    private boolean isVerified(UUID userId) {
        entityManager.flush();
        entityManager.clear();
        return users.findById(userId).orElseThrow().isEmailVerified();
    }

    private int tokenCount(UUID userId) {
        entityManager.flush();
        return jdbc.queryForObject("select count(*) from email_verification_tokens where user_id = ?", Integer.class, userId);
    }

    @Test
    void theApplicationHasAnEmailSenderEvenWithoutSmtpAndTestsUseTheFake() {
        assertTrue(emailSender instanceof FakeEmailSender);
    }

    // ---- creation and use are stamped with the database WALL CLOCK, not the transaction start ----

    @Test
    void creationAndExpiryComeFromTheDatabaseWallClockNotTheTransactionStart() {
        User user = newUser();                          // starts the transaction
        jdbc.execute("select pg_sleep(0.05)");          // 50 ms of real time pass inside the same transaction

        service.requestVerification(user.getId());
        entityManager.flush();

        // CURRENT_TIMESTAMP is frozen at transaction start, so a wall-clock stamp is at least 50 ms later.
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "select created_at >= CURRENT_TIMESTAMP + interval '50 milliseconds' "
                        + "from email_verification_tokens where user_id = ?", Boolean.class, user.getId()));
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "select created_at <= clock_timestamp() from email_verification_tokens where user_id = ?",
                Boolean.class, user.getId()));
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "select expires_at - created_at = interval '24 hours' from email_verification_tokens where user_id = ?",
                Boolean.class, user.getId()));
    }

    @Test
    void usedAtIsTheDatabaseWallClockNotTheTransactionStart() {
        User user = newUser();
        service.requestVerification(user.getId());
        jdbc.execute("select pg_sleep(0.05)");

        service.verify(sender.lastToken());
        entityManager.flush();

        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "select used_at >= CURRENT_TIMESTAMP + interval '50 milliseconds' "
                        + "from email_verification_tokens where user_id = ?", Boolean.class, user.getId()));
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "select used_at <= clock_timestamp() from email_verification_tokens where user_id = ?",
                Boolean.class, user.getId()));
    }

    @Test
    void theAuditEventSaysHowTheEmailWasDelivered() {
        User user = newUser();

        service.requestVerification(user.getId());
        entityManager.flush();

        assertEquals("fake", jdbc.queryForObject(
                "select details ->> 'channel' from audit_events where subject_id = ? and action = 'VERIFICATION_EMAIL_SENT'",
                String.class, user.getId()));
    }

    // ---- sending and verifying ----

    @Test
    void sendingStoresOnlyTheHashAndTheLinkVerifiesTheUser() {
        User user = newUser();

        service.requestVerification(user.getId());

        assertEquals(1, sender.sent().size());
        assertEquals(user.getEmail(), sender.last().to());
        String raw = sender.lastToken();
        List<String> hashes = jdbc.queryForList(
                "select token_hash from email_verification_tokens where user_id = ?", String.class, user.getId());
        assertEquals(List.of(SecureTokens.sha256Hex(raw)), hashes);
        assertNotEquals(raw, hashes.get(0));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from email_verification_tokens where token_hash = ?", Integer.class, raw));

        assertFalse(isVerified(user.getId()));
        service.verify(raw);
        assertTrue(isVerified(user.getId()));
    }

    @Test
    void aTokenWorksOnlyOnce() {
        User user = newUser();
        service.requestVerification(user.getId());
        String raw = sender.lastToken();

        service.verify(raw);

        assertThrows(InvalidVerificationTokenException.class, () -> service.verify(raw));
    }

    @Test
    void aTokenPastItsExpiryIsRefused() {
        User user = newUser();
        service.requestVerification(user.getId());
        String raw = sender.lastToken();

        age(user.getId(), Duration.ofHours(25));         // expired an hour ago

        assertThrows(InvalidVerificationTokenException.class, () -> service.verify(raw));
        assertFalse(isVerified(user.getId()));
    }

    @Test
    void aTokenThatHasReachedItsExpiryInstantIsRefused() {
        User user = newUser();
        service.requestVerification(user.getId());
        String raw = sender.lastToken();
        entityManager.flush();
        // Expiry is set to "right now" on the database clock; by the time of the check the clock is at or past it,
        // and the query requires expires_at to be strictly in the future.
        jdbc.update("update email_verification_tokens set expires_at = clock_timestamp() where user_id = ?", user.getId());
        jdbc.execute("select pg_sleep(0.01)");
        entityManager.clear();

        assertThrows(InvalidVerificationTokenException.class, () -> service.verify(raw));
        assertFalse(isVerified(user.getId()));
    }

    @Test
    void aTokenWithAnHourLeftStillWorks() {
        User user = newUser();
        service.requestVerification(user.getId());
        String raw = sender.lastToken();

        age(user.getId(), Duration.ofHours(23));

        service.verify(raw);
        assertTrue(isVerified(user.getId()));
    }

    @Test
    void anExpiredTokenIsRefusedByTheConsumeQueryItself() {
        User user = newUser();
        service.requestVerification(user.getId());
        age(user.getId(), Duration.ofHours(25));
        UUID tokenId = tokens.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).orElseThrow().getId();

        assertEquals(0, tokens.markUsedIfUsable(tokenId));
    }

    @Test
    void theConsumeQueryWorksExactlyOnceForAFreshToken() {
        User user = newUser();
        service.requestVerification(user.getId());
        UUID tokenId = tokens.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).orElseThrow().getId();

        assertEquals(1, tokens.markUsedIfUsable(tokenId));
        assertEquals(0, tokens.markUsedIfUsable(tokenId));
    }

    @Test
    void aRevokedTokenCannotBeConsumed() {
        User user = newUser();
        service.requestVerification(user.getId());
        UUID tokenId = tokens.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).orElseThrow().getId();
        entityManager.flush();
        jdbc.update("update email_verification_tokens set revoked_at = clock_timestamp() where id = ?", tokenId);

        assertEquals(0, tokens.markUsedIfUsable(tokenId));
    }

    @Test
    void unknownAndGarbageTokensAreRejectedTheSameWay() {
        assertThrows(InvalidVerificationTokenException.class, () -> service.verify("not-a-real-token"));
        assertThrows(InvalidVerificationTokenException.class, () -> service.verify(""));
    }

    @Test
    void aNewEmailRevokesTheOlderLink() {
        User user = newUser();
        service.requestVerification(user.getId());
        String first = sender.lastToken();

        age(user.getId(), Duration.ofHours(1));
        service.requestVerification(user.getId());
        String second = sender.lastToken();

        assertNotEquals(first, second);
        assertThrows(InvalidVerificationTokenException.class, () -> service.verify(first));
        service.verify(second);
        assertTrue(isVerified(user.getId()));
    }

    @Test
    void verifyingRevokesTheOtherOutstandingTokens() {
        User user = newUser();
        service.requestVerification(user.getId());
        service.verify(sender.lastToken());
        entityManager.flush();

        assertEquals(0, jdbc.queryForObject(
                "select count(*) from email_verification_tokens where user_id = ? and used_at is null and revoked_at is null",
                Integer.class, user.getId()));
    }

    // ---- rate limits: 1 per hour, 5 per rolling 24 hours ----

    @Test
    void aSecondEmailWithinAnHourIsRefusedAndAnHourLaterAllowed() {
        User user = newUser();
        service.requestVerification(user.getId());

        age(user.getId(), Duration.ofMinutes(59));       // the first email is now 59 minutes old
        RateLimitExceededException refused =
                assertThrows(RateLimitExceededException.class, () -> service.requestVerification(user.getId()));
        // about one minute left: a little under, because real time passed since the token was made
        assertTrue(refused.getRetryAfter().compareTo(Duration.ZERO) > 0);
        assertTrue(refused.getRetryAfter().compareTo(Duration.ofMinutes(1)) <= 0);
        assertEquals(1, sender.sent().size());

        age(user.getId(), Duration.ofMinutes(1));        // now at least an hour old
        service.requestVerification(user.getId());
        assertEquals(2, sender.sent().size());
    }

    @Test
    void atMostFiveEmailsInARolling24Hours() {
        User user = newUser();
        for (int i = 0; i < 5; i++) {
            service.requestVerification(user.getId());
            age(user.getId(), Duration.ofMinutes(61));
        }
        // The first email is now a little over 305 minutes old; five tokens exist inside the last 24 hours.
        RateLimitExceededException refused =
                assertThrows(RateLimitExceededException.class, () -> service.requestVerification(user.getId()));
        assertEquals(5, sender.sent().size());
        Duration expected = Duration.ofHours(24).minusMinutes(305);
        assertTrue(refused.getRetryAfter().compareTo(expected) <= 0);
        assertTrue(refused.getRetryAfter().compareTo(expected.minusMinutes(5)) > 0);

        // Once the first email is more than 24 hours old it leaves the window and a sixth is allowed.
        age(user.getId(), refused.getRetryAfter().plusSeconds(1));
        service.requestVerification(user.getId());
        assertEquals(6, sender.sent().size());
    }

    @Test
    void theLimitIsPerUser() {
        User first = newUser();
        User second = newUser();
        service.requestVerification(first.getId());

        service.requestVerification(second.getId());

        assertEquals(2, sender.sent().size());
    }

    // ---- failed delivery ----

    @Test
    void aFailedSendDeletesOnlyTheNewTokenAndKeepsThePreviousLinkWorking() {
        User user = newUser();
        service.requestVerification(user.getId());
        String working = sender.lastToken();
        UUID previousId = tokens.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).orElseThrow().getId();

        age(user.getId(), Duration.ofHours(2));
        sender.failFromNowOn(true);
        assertThrows(EmailSendException.class, () -> service.requestVerification(user.getId()));

        assertEquals(1, tokenCount(user.getId()));
        assertEquals(previousId, tokens.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).orElseThrow().getId());
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from email_verification_tokens where id = ? and (used_at is not null or revoked_at is not null)",
                Integer.class, previousId));
        service.verify(working);                       // the earlier link still works
        assertTrue(isVerified(user.getId()));
    }

    @Test
    void aFailedSendDoesNotUseUpTheQuota() {
        User user = newUser();
        service.requestVerification(user.getId());
        age(user.getId(), Duration.ofHours(2));
        sender.failFromNowOn(true);
        assertThrows(EmailSendException.class, () -> service.requestVerification(user.getId()));

        sender.failFromNowOn(false);
        service.requestVerification(user.getId());      // not blocked by the failed attempt

        assertEquals(2, sender.sent().size());
    }

    // ---- no mail server: never claim delivery ----

    private EmailVerificationService serviceWithNoMailServer() {
        return new EmailVerificationService(users, tokens, audits, new UnavailableEmailSender(),
                databaseTime, transactionManager, "https://app.example.test");
    }

    @Test
    void withNoMailServerThePreviousLinkStaysValidAndNothingIsAudited() {
        User user = newUser();
        service.requestVerification(user.getId());
        String working = sender.lastToken();
        UUID previousId = tokens.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).orElseThrow().getId();
        age(user.getId(), Duration.ofHours(2));

        assertThrows(EmailDeliveryUnavailableException.class,
                () -> serviceWithNoMailServer().requestVerification(user.getId()));

        assertEquals(1, tokenCount(user.getId()));
        assertEquals(previousId, tokens.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).orElseThrow().getId());
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from audit_events where subject_id = ? and action = 'VERIFICATION_EMAIL_SENT'",
                Integer.class, user.getId()), "only the first, real send is recorded");
        service.verify(working);
        assertTrue(isVerified(user.getId()));
    }

    @Test
    void withNoMailServerTheQuotaIsNotUsedUp() {
        User user = newUser();

        for (int attempt = 0; attempt < 8; attempt++) {  // far more than 5 per day, and no waiting between them
            assertThrows(EmailDeliveryUnavailableException.class,
                    () -> serviceWithNoMailServer().requestVerification(user.getId()));
        }

        assertEquals(0, tokenCount(user.getId()));
        service.requestVerification(user.getId());       // a working mail server is not blocked by those attempts
        assertEquals(1, sender.sent().size());
    }

    @Test
    void withNoMailServerRegistrationStillSucceeds() {
        User user = newUser();

        serviceWithNoMailServer().sendAfterRegistration(user.getId());      // must not throw

        assertEquals(0, tokenCount(user.getId()));
    }

    @Test
    void aVerifiedUserCannotRequestAnotherEmail() {
        User user = newUser();
        service.requestVerification(user.getId());
        service.verify(sender.lastToken());
        age(user.getId(), Duration.ofHours(2));

        assertThrows(EmailAlreadyVerifiedException.class, () -> service.requestVerification(user.getId()));
    }

    @Test
    void sendingAndVerifyingAreAuditedWithoutSecrets() {
        User user = newUser();
        service.requestVerification(user.getId());
        String raw = sender.lastToken();
        service.verify(raw);
        entityManager.flush();

        // Both events carry the same transaction time inside one test transaction, so their order is not asserted.
        List<AuditAction> actions = audits.findBySubjectTypeAndSubjectIdOrderByOccurredAtAsc(
                AuditSubjectType.USER, user.getId()).stream().map(AuditEvent::getAction).toList();
        assertEquals(2, actions.size());
        assertTrue(actions.contains(AuditAction.VERIFICATION_EMAIL_SENT));
        assertTrue(actions.contains(AuditAction.EMAIL_VERIFIED));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from audit_events where details::text like ?", Integer.class, "%" + raw + "%"));
    }

    @Test
    void sendAfterRegistrationNeverThrowsEvenIfTheMailServerIsDown() {
        User user = newUser();
        sender.failFromNowOn(true);

        service.sendAfterRegistration(user.getId());

        assertTrue(sender.sent().isEmpty());
    }
}
