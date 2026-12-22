package com.hotelmanagement.auth.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditEventRepository;
import com.hotelmanagement.email.EmailDeliveryUnavailableException;
import com.hotelmanagement.email.EmailSendException;
import com.hotelmanagement.email.UnavailableEmailSender;
import com.hotelmanagement.testsupport.ClockDatabaseTime;
import com.hotelmanagement.testsupport.FakeEmailSender;
import com.hotelmanagement.testsupport.MutableClock;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

/** Rules of the verification service with mocked repositories, a fake mail sender and a movable clock. */
class EmailVerificationServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-22T12:00:00Z");

    private UserRepository users;
    private EmailVerificationTokenRepository tokens;
    private AuditEventRepository audits;
    private FakeEmailSender sender;
    private MutableClock clock;
    private EmailVerificationService service;
    private User user;
    private UUID userId;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        tokens = mock(EmailVerificationTokenRepository.class);
        audits = mock(AuditEventRepository.class);
        sender = new FakeEmailSender();
        clock = new MutableClock(T0);
        service = new EmailVerificationService(users, tokens, audits, sender, new ClockDatabaseTime(clock),
                mock(PlatformTransactionManager.class), "https://app.example.test/");

        user = new User("Ada", "ada@example.com", "placeholder");
        userId = user.getId();
        when(users.findByIdForUpdate(userId)).thenReturn(Optional.of(user));
        when(tokens.saveAndFlush(any(EmailVerificationToken.class))).thenAnswer(call -> call.getArgument(0));
    }

    // ---- sending ----

    @Test
    void sendsALinkToTheUsersOwnAddressAndStoresOnlyTheHash() {
        service.requestVerification(userId);

        assertEquals(1, sender.sent().size());
        assertEquals("ada@example.com", sender.last().to());
        String raw = sender.lastToken();
        assertTrue(sender.last().textBody().contains("https://app.example.test/verify-email?token=" + raw));

        ArgumentCaptor<EmailVerificationToken> saved = ArgumentCaptor.forClass(EmailVerificationToken.class);
        verify(tokens).saveAndFlush(saved.capture());
        EmailVerificationToken stored = saved.getValue();
        assertTrue(stored.isUsable(T0));
        assertEquals(T0.plus(Duration.ofHours(24)), stored.getExpiresAt());
        assertTrue(stored.matchesEmail("ada@example.com"));
        // The stored hash is not the token, and hashing the emailed token gives it.
        assertNotEquals(raw, stored.getTokenHash());
        assertEquals(SecureTokens.sha256Hex(raw), stored.getTokenHash());
    }

    @Test
    void afterASuccessfulSendOlderTokensAreRevokedAndTheSendIsAudited() {
        EmailVerificationToken older = EmailVerificationToken.issue(user, SecureTokens.sha256Hex("older"), T0.minus(Duration.ofHours(3)));
        when(tokens.findByUserIdAndUsedAtIsNullAndRevokedAtIsNull(userId)).thenReturn(List.of(older));

        service.requestVerification(userId);

        assertFalse(older.isUsable(T0));
        ArgumentCaptor<AuditEvent> audit = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).save(audit.capture());
        assertEquals(AuditAction.VERIFICATION_EMAIL_SENT, audit.getValue().getAction());
        assertEquals(userId, audit.getValue().getActorUserId());
        assertEquals("fake", audit.getValue().getDetails().get("channel"));
    }

    @Test
    void theUserRowIsLockedBeforeTokensAreChangedInBothTransactionsOfASend() {
        service.requestVerification(userId);

        // once to check the limits and create the token, once more before older tokens are revoked
        verify(users, times(2)).findByIdForUpdate(userId);
    }

    // ---- no mail server: never claim delivery ----

    @Test
    void withNoMailServerTheRequestFailsAndLeavesEverythingAsItWas() {
        EmailVerificationService unconfigured = new EmailVerificationService(users, tokens, audits,
                new UnavailableEmailSender(), new ClockDatabaseTime(clock),
                mock(PlatformTransactionManager.class), "https://app.example.test");
        EmailVerificationToken older = EmailVerificationToken.issue(user, SecureTokens.sha256Hex("older"), T0.minus(Duration.ofHours(3)));
        when(tokens.findByUserIdAndUsedAtIsNullAndRevokedAtIsNull(userId)).thenReturn(List.of(older));

        assertThrows(EmailDeliveryUnavailableException.class, () -> unconfigured.requestVerification(userId));

        ArgumentCaptor<EmailVerificationToken> issuedNow = ArgumentCaptor.forClass(EmailVerificationToken.class);
        verify(tokens).saveAndFlush(issuedNow.capture());
        verify(tokens).deleteById(issuedNow.getValue().getId());      // the new token is discarded
        verify(tokens, never()).deleteById(older.getId());
        assertTrue(older.isUsable(T0), "the previous valid link must survive");
        verify(audits, never()).save(any());                          // nothing is claimed as sent
    }

    @Test
    void withNoMailServerRegistrationStillSucceedsAndNothingIsKept() {
        EmailVerificationService unconfigured = new EmailVerificationService(users, tokens, audits,
                new UnavailableEmailSender(), new ClockDatabaseTime(clock),
                mock(PlatformTransactionManager.class), "https://app.example.test");

        unconfigured.sendAfterRegistration(userId);      // must not throw

        verify(tokens).deleteById(any(UUID.class));
        verify(audits, never()).save(any());
    }

    @Test
    void aSendFailureDeletesTheNewTokenKeepsOldOnesAndWritesNoAudit() {
        EmailVerificationToken older = EmailVerificationToken.issue(user, SecureTokens.sha256Hex("older"), T0.minus(Duration.ofHours(3)));
        when(tokens.findByUserIdAndUsedAtIsNullAndRevokedAtIsNull(userId)).thenReturn(List.of(older));
        sender.failFromNowOn(true);

        assertThrows(EmailSendException.class, () -> service.requestVerification(userId));

        // Only the token issued by this attempt is deleted; the earlier one is neither deleted nor revoked.
        ArgumentCaptor<EmailVerificationToken> issuedNow = ArgumentCaptor.forClass(EmailVerificationToken.class);
        verify(tokens).saveAndFlush(issuedNow.capture());
        verify(tokens).deleteById(issuedNow.getValue().getId());
        verify(tokens, never()).deleteById(older.getId());
        verify(tokens, never()).delete(any());
        assertTrue(older.isUsable(T0), "the user's earlier link must keep working");
        verify(audits, never()).save(any());
    }

    @Test
    void anAlreadyVerifiedUserGetsNoEmail() {
        user.markEmailVerified(T0);

        assertThrows(EmailAlreadyVerifiedException.class, () -> service.requestVerification(userId));

        assertTrue(sender.sent().isEmpty());
        verify(tokens, never()).saveAndFlush(any());
    }

    @Test
    void aSecondRequestWithinAnHourIsRefusedWithTheTimeLeft() {
        EmailVerificationToken recent = EmailVerificationToken.issue(user, SecureTokens.sha256Hex("recent"), T0.minus(Duration.ofMinutes(10)));
        when(tokens.findFirstByUserIdOrderByCreatedAtDesc(userId)).thenReturn(Optional.of(recent));

        RateLimitExceededException refused =
                assertThrows(RateLimitExceededException.class, () -> service.requestVerification(userId));

        assertEquals(Duration.ofMinutes(50), refused.getRetryAfter());
        assertTrue(sender.sent().isEmpty());
        verify(tokens, never()).saveAndFlush(any());
    }

    @Test
    void aRequestExactlyAnHourAfterTheLastIsAllowed() {
        EmailVerificationToken last = EmailVerificationToken.issue(user, SecureTokens.sha256Hex("last"), T0.minus(Duration.ofHours(1)));
        when(tokens.findFirstByUserIdOrderByCreatedAtDesc(userId)).thenReturn(Optional.of(last));
        when(tokens.countByUserIdAndCreatedAtAfter(eq(userId), any())).thenReturn(1L);

        service.requestVerification(userId);

        assertEquals(1, sender.sent().size());
    }

    @Test
    void aSixthRequestInADayIsRefusedUntilTheOldestAgesOut() {
        EmailVerificationToken last = EmailVerificationToken.issue(user, SecureTokens.sha256Hex("last"), T0.minus(Duration.ofHours(2)));
        EmailVerificationToken oldest = EmailVerificationToken.issue(user, SecureTokens.sha256Hex("oldest"), T0.minus(Duration.ofHours(20)));
        when(tokens.findFirstByUserIdOrderByCreatedAtDesc(userId)).thenReturn(Optional.of(last));
        when(tokens.countByUserIdAndCreatedAtAfter(eq(userId), any())).thenReturn(5L);
        when(tokens.findFirstByUserIdAndCreatedAtAfterOrderByCreatedAtAsc(eq(userId), any())).thenReturn(Optional.of(oldest));

        RateLimitExceededException refused =
                assertThrows(RateLimitExceededException.class, () -> service.requestVerification(userId));

        assertEquals(Duration.ofHours(4), refused.getRetryAfter());
        assertTrue(sender.sent().isEmpty());
    }

    @Test
    void creationAndExpiryAreStampedFromTheDatabaseTimeSource() {
        clock.set(Instant.parse("2027-03-04T05:06:07Z"));

        service.requestVerification(userId);

        ArgumentCaptor<EmailVerificationToken> saved = ArgumentCaptor.forClass(EmailVerificationToken.class);
        verify(tokens).saveAndFlush(saved.capture());
        assertEquals(Instant.parse("2027-03-04T05:06:07Z"), saved.getValue().getCreatedAt());
        assertEquals(Instant.parse("2027-03-05T05:06:07Z"), saved.getValue().getExpiresAt());
    }

    @Test
    void theConsumeQueryUsesTheDatabaseWallClockNotTheTransactionStartTime() throws Exception {
        // markUsedIfUsable(UUID) is the only signature: there is no way to pass an application-side "now".
        assertEquals(1, java.util.Arrays.stream(EmailVerificationTokenRepository.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("markUsedIfUsable")).count());
        assertEquals(1, EmailVerificationTokenRepository.class
                .getDeclaredMethod("markUsedIfUsable", UUID.class).getParameterCount());
        String sql = EmailVerificationTokenRepository.class.getDeclaredMethod("markUsedIfUsable", UUID.class)
                .getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
        assertTrue(sql.contains("expires_at > clock_timestamp()"), sql);
        assertTrue(sql.contains("used_at = clock_timestamp()"), sql);
        // CURRENT_TIMESTAMP / now() are frozen at transaction start and would go stale while waiting for a lock.
        String lower = sql.toLowerCase();
        assertFalse(lower.contains("current_timestamp"), sql);
        assertFalse(lower.contains("now()"), sql);
    }

    @Test
    void theDailyWindowQueryUsesTheLast24HoursFromTheTimeSource() {
        service.requestVerification(userId);

        verify(tokens).countByUserIdAndCreatedAtAfter(userId, T0.minus(Duration.ofHours(24)));
    }

    @Test
    void registrationNeverFailsBecauseTheEmailCouldNotBeSent() {
        sender.failFromNowOn(true);

        service.sendAfterRegistration(userId);      // must not throw

        verify(tokens).deleteById(any(UUID.class));
    }

    @Test
    void registrationNeverFailsBecauseOfAnyOtherProblemEither() {
        when(users.findByIdForUpdate(userId)).thenReturn(Optional.empty());

        service.sendAfterRegistration(userId);      // must not throw

        assertTrue(sender.sent().isEmpty());
    }

    // ---- verifying ----

    private EmailVerificationToken issued(String raw, Instant at) {
        EmailVerificationToken token = EmailVerificationToken.issue(user, SecureTokens.sha256Hex(raw), at);
        when(tokens.findByTokenHash(SecureTokens.sha256Hex(raw))).thenReturn(Optional.of(token));
        return token;
    }

    @Test
    void aValidTokenVerifiesTheEmailAndRevokesTheRest() {
        EmailVerificationToken token = issued("good", T0);
        EmailVerificationToken other = EmailVerificationToken.issue(user, SecureTokens.sha256Hex("other"), T0);
        when(tokens.markUsedIfUsable(token.getId())).thenReturn(1);
        when(tokens.findByUserIdAndUsedAtIsNullAndRevokedAtIsNull(userId)).thenReturn(List.of(other));

        service.verify("good");

        assertTrue(user.isEmailVerified());
        assertFalse(other.isUsable(T0));
        ArgumentCaptor<AuditEvent> audit = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).save(audit.capture());
        assertEquals(AuditAction.EMAIL_VERIFIED, audit.getValue().getAction());
    }

    @Test
    void theTokenIsLookedUpOnlyByItsHash() {
        EmailVerificationToken token = issued("good", T0);
        when(tokens.markUsedIfUsable(token.getId())).thenReturn(1);

        service.verify("  good  ");

        verify(tokens).findByTokenHash(SecureTokens.sha256Hex("good"));
        verify(tokens, never()).findByTokenHash("good");
    }

    @Test
    void blankAndNullTokensAreInvalid() {
        assertThrows(InvalidVerificationTokenException.class, () -> service.verify(null));
        assertThrows(InvalidVerificationTokenException.class, () -> service.verify("   "));
    }

    @Test
    void anUnknownTokenIsInvalid() {
        when(tokens.findByTokenHash(any())).thenReturn(Optional.empty());

        assertThrows(InvalidVerificationTokenException.class, () -> service.verify("nope"));
        assertFalse(user.isEmailVerified());
    }

    @Test
    void aTokenThatCannotBeConsumedIsInvalidAndVerifiesNothing() {
        EmailVerificationToken token = issued("late", T0.minus(Duration.ofHours(25)));
        when(tokens.markUsedIfUsable(token.getId())).thenReturn(0);

        assertThrows(InvalidVerificationTokenException.class, () -> service.verify("late"));

        assertFalse(user.isEmailVerified());
        verify(audits, never()).save(any());
    }

    @Test
    void aTokenForAnAddressTheAccountNoLongerHasIsInvalidAndIsNeverConsumed() {
        User other = new User("Ada", "old-address@example.com", "placeholder");
        EmailVerificationToken token = EmailVerificationToken.issue(other, SecureTokens.sha256Hex("stale"), T0);
        when(tokens.findByTokenHash(SecureTokens.sha256Hex("stale"))).thenReturn(Optional.of(token));
        when(users.findByIdForUpdate(other.getId())).thenReturn(Optional.of(user));   // account now has another address

        assertThrows(InvalidVerificationTokenException.class, () -> service.verify("stale"));

        assertFalse(user.isEmailVerified());
        verify(tokens, never()).markUsedIfUsable(any());
    }

    @Test
    void verifyLocksTheUserBeforeConsumingTheTokenSoTheDatabaseClockIsReadAfterAnyWait() {
        EmailVerificationToken token = issued("good", T0);
        when(tokens.markUsedIfUsable(token.getId())).thenReturn(1);

        service.verify("good");

        org.mockito.InOrder order = inOrder(users, tokens);
        order.verify(users).findByIdForUpdate(userId);
        order.verify(tokens).markUsedIfUsable(token.getId());
    }

    @Test
    void allFailuresCarryTheSameMessage() {
        when(tokens.findByTokenHash(any())).thenReturn(Optional.empty());
        InvalidVerificationTokenException unknown =
                assertThrows(InvalidVerificationTokenException.class, () -> service.verify("x"));
        EmailVerificationToken token = issued("late", T0);
        when(tokens.markUsedIfUsable(token.getId())).thenReturn(0);
        InvalidVerificationTokenException unusable =
                assertThrows(InvalidVerificationTokenException.class, () -> service.verify("late"));

        assertEquals(unknown.getMessage(), unusable.getMessage());
    }
}
