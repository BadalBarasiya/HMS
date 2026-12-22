package com.hotelmanagement.auth.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.user.User;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EmailVerificationTokenTest {

    private static final Instant T0 = Instant.parse("2026-12-22T00:00:00Z");
    private static final String HASH = SecureTokens.sha256Hex("some-token");

    private User user;
    private EmailVerificationToken token;

    @BeforeEach
    void setUp() {
        user = new User("Asha", "Asha@Example.COM", "hash");
        token = EmailVerificationToken.issue(user, HASH, T0);
    }

    @Test
    void issueBindsTheTokenToTheUsersEmailAndExpiresAfterTwentyFourHours() {
        assertSame(user, token.getUser());
        assertEquals("asha@example.com", token.getEmail());
        assertEquals(HASH, token.getTokenHash());
        assertEquals(T0, token.getCreatedAt());
        assertEquals(T0.plus(Duration.ofHours(24)), token.getExpiresAt());
        assertNull(token.getUsedAt());
        assertNull(token.getRevokedAt());
    }

    @Test
    void issueRefusesAnythingThatIsNotASha256Hex() {
        assertThrows(IllegalArgumentException.class, () -> EmailVerificationToken.issue(user, "plain-token", T0));
        assertThrows(IllegalArgumentException.class, () -> EmailVerificationToken.issue(user, HASH.toUpperCase(), T0));
        assertThrows(IllegalArgumentException.class, () -> EmailVerificationToken.issue(user, HASH.substring(1), T0));
        assertThrows(NullPointerException.class, () -> EmailVerificationToken.issue(user, null, T0));
    }

    @Test
    void isUsableUntilTheExactExpiryInstant() {
        Instant expiry = token.getExpiresAt();

        assertTrue(token.isUsable(T0));
        assertTrue(token.isUsable(expiry.minusMillis(1)));
        assertFalse(token.isUsable(expiry));
        assertFalse(token.isUsable(expiry.plusSeconds(1)));
    }

    @Test
    void markUsedWorksOnceOnly() {
        Instant now = T0.plusSeconds(30);

        token.markUsed(now);

        assertEquals(now, token.getUsedAt());
        assertFalse(token.isUsable(now));
        assertThrows(InvalidVerificationTokenException.class, () -> token.markUsed(now.plusSeconds(1)));
        assertEquals(now, token.getUsedAt());
    }

    @Test
    void markUsedAfterExpiryFailsAndLeavesTheTokenUnused() {
        assertThrows(InvalidVerificationTokenException.class, () -> token.markUsed(token.getExpiresAt()));

        assertNull(token.getUsedAt());
    }

    @Test
    void revokedTokensCannotBeUsed() {
        token.revoke(T0.plusSeconds(10));

        assertEquals(T0.plusSeconds(10), token.getRevokedAt());
        assertFalse(token.isUsable(T0.plusSeconds(11)));
        assertThrows(InvalidVerificationTokenException.class, () -> token.markUsed(T0.plusSeconds(11)));
        assertNull(token.getUsedAt());
    }

    @Test
    void revokeKeepsTheFirstTimeAndNeverOverridesAUsedToken() {
        token.revoke(T0.plusSeconds(10));
        token.revoke(T0.plusSeconds(20));
        assertEquals(T0.plusSeconds(10), token.getRevokedAt());

        EmailVerificationToken used = EmailVerificationToken.issue(user, HASH, T0);
        used.markUsed(T0.plusSeconds(5));
        used.revoke(T0.plusSeconds(6));
        assertNull(used.getRevokedAt());
        assertEquals(T0.plusSeconds(5), used.getUsedAt());
    }

    @Test
    void theSameGenericExceptionCoversEveryUnusableCase() {
        EmailVerificationToken used = EmailVerificationToken.issue(user, HASH, T0);
        used.markUsed(T0.plusSeconds(1));
        EmailVerificationToken revoked = EmailVerificationToken.issue(user, HASH, T0);
        revoked.revoke(T0.plusSeconds(1));
        Instant late = T0.plus(Duration.ofDays(2));

        String expired = assertThrows(InvalidVerificationTokenException.class, () -> token.markUsed(late)).getMessage();
        String alreadyUsed = assertThrows(InvalidVerificationTokenException.class, () -> used.markUsed(T0.plusSeconds(2))).getMessage();
        String wasRevoked = assertThrows(InvalidVerificationTokenException.class, () -> revoked.markUsed(T0.plusSeconds(2))).getMessage();

        assertEquals(expired, alreadyUsed);
        assertEquals(expired, wasRevoked);
    }

    @Test
    void matchesEmailOnlyForTheAddressItWasSentTo() {
        assertTrue(token.matchesEmail("asha@example.com"));
        assertTrue(token.matchesEmail("  ASHA@example.com "));
        assertFalse(token.matchesEmail("someone.else@example.com"));
        assertFalse(token.matchesEmail(null));
    }
}
