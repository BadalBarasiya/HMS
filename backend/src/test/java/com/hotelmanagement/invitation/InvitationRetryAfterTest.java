package com.hotelmanagement.invitation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.common.TimingPolicy;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationRole;
import com.hotelmanagement.user.User;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import com.hotelmanagement.common.ApiError;

/** Pure tests (no Spring, no database) of the retry duration carried by cooldown exceptions and its formatting. */
class InvitationRetryAfterTest {

    private static final Instant T0 = Instant.parse("2026-12-23T00:00:00Z");

    private final InvitationExceptionHandler handler = new InvitationExceptionHandler();

    private OrganizationInvitation newInvitation() {
        return OrganizationInvitation.create(
                new Organization("Acme"),
                new User("Invitee", "invitee@example.com", "hash"),
                OrganizationRole.ORGANIZATION_MEMBER,
                new User("Inviter", "inviter@example.com", "hash"),
                T0);
    }

    // ----- the duration carried by the exception ---------------------------------------------------

    @Test
    void resendTooSoonCarriesTheExactTimeLeft() {
        OrganizationInvitation invitation = newInvitation();
        Instant tenMinutesIn = T0.plus(Duration.ofMinutes(10));

        InvitationResendTooSoonException exception =
                assertThrows(InvitationResendTooSoonException.class, () -> invitation.resend(tenMinutesIn));

        assertEquals(Duration.ofMinutes(50), exception.getRetryAfter());
    }

    @Test
    void resendRetryAfterShrinksToOneMillisecondJustBeforeTheIntervalEnds() {
        OrganizationInvitation invitation = newInvitation();
        Instant almost = T0.plus(TimingPolicy.INVITATION_RESEND_INTERVAL).minusMillis(1);

        InvitationResendTooSoonException exception =
                assertThrows(InvitationResendTooSoonException.class, () -> invitation.resend(almost));

        assertEquals(Duration.ofMillis(1), exception.getRetryAfter());
    }

    @Test
    void resendIsAllowedExactlyWhenTheIntervalEnds() {
        OrganizationInvitation invitation = newInvitation();
        invitation.resend(T0.plus(TimingPolicy.INVITATION_RESEND_INTERVAL));
        assertEquals(2, invitation.getSendCount());
    }

    @Test
    void theAgreedTimingValuesAreUnchanged() {
        assertEquals(Duration.ofDays(7), TimingPolicy.INVITATION_EXPIRY);
        assertEquals(Duration.ofHours(1), TimingPolicy.DECLINE_COOLDOWN);
        assertEquals(Duration.ofHours(1), TimingPolicy.INVITATION_RESEND_INTERVAL);
        assertEquals(50, TimingPolicy.MAX_PENDING_INVITATIONS_PER_ORGANIZATION);
    }

    @Test
    void aRetryDurationMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new DeclineCooldownException("x", Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> new InvitationResendTooSoonException("x", Duration.ofSeconds(-1)));
        assertThrows(NullPointerException.class, () -> new DeclineCooldownException("x", null));
    }

    @Test
    void bothCooldownKindsShareOneBaseType() {
        assertTrue(new DeclineCooldownException("x", Duration.ofSeconds(1)) instanceof InvitationRateLimitedException);
        assertTrue(new InvitationResendTooSoonException("x", Duration.ofSeconds(1))
                instanceof InvitationRateLimitedException);
    }

    // ----- Retry-After formatting ------------------------------------------------------------------

    @Test
    void retryAfterIsWholeSecondsRoundedUpWithAMinimumOfOne() {
        assertEquals(1, InvitationExceptionHandler.retryAfterSeconds(Duration.ofMillis(1)));
        assertEquals(1, InvitationExceptionHandler.retryAfterSeconds(Duration.ofMillis(1000)));
        assertEquals(2, InvitationExceptionHandler.retryAfterSeconds(Duration.ofMillis(1001)));
        assertEquals(3600, InvitationExceptionHandler.retryAfterSeconds(Duration.ofHours(1)));
        assertEquals(3600, InvitationExceptionHandler.retryAfterSeconds(Duration.ofMillis(3_599_001)));
        assertEquals(3601, InvitationExceptionHandler.retryAfterSeconds(Duration.ofMillis(3_600_001)));
    }

    @Test
    void handlerWritesStatusHeaderAndCodeForBothCooldownKinds() {
        ResponseEntity<ApiError> resend = handler.handleResendTooSoon(
                new InvitationResendTooSoonException("x", Duration.ofMinutes(20)));
        ResponseEntity<ApiError> cooldown = handler.handleDeclineCooldown(
                new DeclineCooldownException("x", Duration.ofSeconds(90)));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, resend.getStatusCode());
        assertEquals("1200", resend.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        assertEquals("RATE_LIMITED", resend.getBody().code());

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, cooldown.getStatusCode());
        assertEquals("90", cooldown.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        assertEquals("RATE_LIMITED", cooldown.getBody().code());
        assertNull(cooldown.getBody().errors());
    }
}
