package com.hotelmanagement.invitation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.organization.MembershipStatus;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationMembership;
import com.hotelmanagement.organization.OrganizationRole;
import com.hotelmanagement.user.User;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The invitation state machine, with time passed in so every boundary can be tested exactly. */
class OrganizationInvitationTest {

    private static final Instant T0 = Instant.parse("2026-12-22T00:00:00Z");
    private static final Duration SEVEN_DAYS = Duration.ofDays(7);
    private static final Duration ONE_HOUR = Duration.ofHours(1);

    private Organization organization;
    private User invitee;
    private User inviter;
    private OrganizationInvitation invitation;

    @BeforeEach
    void setUp() {
        organization = new Organization("Harbour Hotels");
        invitee = new User("Invitee", "Invitee@Example.COM", "hash");
        inviter = new User("Inviter", "inviter@example.com", "hash");
        invitation = OrganizationInvitation.create(
                organization, invitee, OrganizationRole.ORGANIZATION_ADMIN, inviter, T0);
    }

    private OrganizationMembership membershipFor(OrganizationInvitation source) {
        return new OrganizationMembership(
                source.getInvitedUser(), source.getOrganization(), source.getRole(), MembershipStatus.ACTIVE);
    }

    private OrganizationInvitation accepted() {
        OrganizationInvitation result = fresh();
        result.accept(T0.plusSeconds(60), membershipFor(result));
        return result;
    }

    private OrganizationInvitation declined() {
        OrganizationInvitation result = fresh();
        result.decline(T0.plusSeconds(60));
        return result;
    }

    private OrganizationInvitation cancelled() {
        OrganizationInvitation result = fresh();
        result.cancel(T0.plusSeconds(60), inviter);
        return result;
    }

    private OrganizationInvitation markedExpired() {
        OrganizationInvitation result = fresh();
        result.markExpired(T0.plus(SEVEN_DAYS).plusSeconds(1));
        return result;
    }

    private OrganizationInvitation fresh() {
        return OrganizationInvitation.create(
                organization, invitee, OrganizationRole.ORGANIZATION_ADMIN, inviter, T0);
    }

    // ----- creation ---------------------------------------------------------------------------------

    @Test
    void createsAPendingInvitationValidForSevenDays() {
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertEquals(T0, invitation.getCreatedAt());
        assertEquals(T0, invitation.getLastSentAt());
        assertEquals(T0.plus(SEVEN_DAYS), invitation.getExpiresAt());
        assertEquals(1, invitation.getSendCount());
        assertNull(invitation.getClosedAt());
        assertNull(invitation.getCancelledBy());
        assertNull(invitation.getMembership());
        assertSame(organization, invitation.getOrganization());
        assertSame(invitee, invitation.getInvitedUser());
        assertSame(inviter, invitation.getInvitedBy());
        assertEquals(OrganizationRole.ORGANIZATION_ADMIN, invitation.getRole());
        assertTrue(invitation.isLive(T0));
    }

    @Test
    void snapshotsTheInvitedEmailInLowerCase() {
        assertEquals("invitee@example.com", invitation.getInvitedEmail());
    }

    @Test
    void cannotInviteYourself() {
        assertThrows(IllegalArgumentException.class, () -> OrganizationInvitation.create(
                organization, inviter, OrganizationRole.ORGANIZATION_MEMBER, inviter, T0));
    }

    @Test
    void requiresEveryArgument() {
        assertThrows(NullPointerException.class, () -> OrganizationInvitation.create(
                null, invitee, OrganizationRole.ORGANIZATION_MEMBER, inviter, T0));
        assertThrows(NullPointerException.class, () -> OrganizationInvitation.create(
                organization, null, OrganizationRole.ORGANIZATION_MEMBER, inviter, T0));
        assertThrows(NullPointerException.class, () -> OrganizationInvitation.create(
                organization, invitee, null, inviter, T0));
        assertThrows(NullPointerException.class, () -> OrganizationInvitation.create(
                organization, invitee, OrganizationRole.ORGANIZATION_MEMBER, null, T0));
        assertThrows(NullPointerException.class, () -> OrganizationInvitation.create(
                organization, invitee, OrganizationRole.ORGANIZATION_MEMBER, inviter, null));
    }

    // ----- expiry is decided by the timestamp ----------------------------------------------------------------

    @Test
    void isLiveUntilTheExactExpiryInstant() {
        Instant expiry = invitation.getExpiresAt();

        assertEquals(InvitationStatus.PENDING, invitation.effectiveStatus(expiry.minusMillis(1)));
        assertTrue(invitation.isLive(expiry.minusMillis(1)));

        assertEquals(InvitationStatus.EXPIRED, invitation.effectiveStatus(expiry));
        assertFalse(invitation.isLive(expiry));

        assertEquals(InvitationStatus.EXPIRED, invitation.effectiveStatus(expiry.plusMillis(1)));
        assertEquals(InvitationStatus.EXPIRED, invitation.effectiveStatus(expiry.plus(Duration.ofDays(400))));
    }

    @Test
    void storedStatusStaysPendingEvenThoughTheInvitationHasExpired() {
        Instant late = invitation.getExpiresAt().plusSeconds(1);

        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertEquals(InvitationStatus.EXPIRED, invitation.effectiveStatus(late));
    }

    @Test
    void closedInvitationsReportTheirStoredStatusAtAnyTime() {
        Instant muchLater = T0.plus(Duration.ofDays(400));

        assertEquals(InvitationStatus.ACCEPTED, accepted().effectiveStatus(muchLater));
        assertEquals(InvitationStatus.DECLINED, declined().effectiveStatus(muchLater));
        assertEquals(InvitationStatus.CANCELLED, cancelled().effectiveStatus(muchLater));
        assertEquals(InvitationStatus.EXPIRED, markedExpired().effectiveStatus(muchLater));
    }

    // ----- accept ---------------------------------------------------------------------------------------------

    @Test
    void acceptClosesTheInvitationAndLinksTheMembership() {
        OrganizationMembership membership = membershipFor(invitation);
        Instant now = T0.plus(Duration.ofDays(2));

        invitation.accept(now, membership);

        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
        assertEquals(now, invitation.getClosedAt());
        assertEquals(now, invitation.getUpdatedAt());
        assertSame(membership, invitation.getMembership());
    }

    @Test
    void acceptWorksUpToOneMillisecondBeforeExpiry() {
        Instant now = invitation.getExpiresAt().minusMillis(1);

        invitation.accept(now, membershipFor(invitation));

        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
        assertTrue(invitation.getClosedAt().isBefore(invitation.getExpiresAt()));
    }

    @Test
    void acceptAtTheExpiryInstantIsRefusedEvenThoughStoredStatusIsPending() {
        Instant now = invitation.getExpiresAt();

        assertThrows(InvitationExpiredException.class, () -> invitation.accept(now, membershipFor(invitation)));

        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertNull(invitation.getClosedAt());
        assertNull(invitation.getMembership());
    }

    @Test
    void acceptLongAfterExpiryIsRefused() {
        Instant now = invitation.getExpiresAt().plus(Duration.ofDays(30));

        assertThrows(InvitationExpiredException.class, () -> invitation.accept(now, membershipFor(invitation)));

        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    @Test
    void acceptTwiceIsRefused() {
        invitation.accept(T0.plusSeconds(10), membershipFor(invitation));

        assertThrows(InvitationNotPendingException.class,
                () -> invitation.accept(T0.plusSeconds(20), membershipFor(invitation)));
    }

    @Test
    void acceptIsRefusedOnceMarkedExpired() {
        OrganizationInvitation expired = markedExpired();

        assertThrows(InvitationNotPendingException.class,
                () -> expired.accept(T0.plusSeconds(10), membershipFor(expired)));
    }

    @Test
    void acceptRefusesAMembershipThatDoesNotMatchTheInvitation() {
        OrganizationMembership otherUser = new OrganizationMembership(
                inviter, organization, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        OrganizationMembership otherOrganization = new OrganizationMembership(
                invitee, new Organization("Another"), OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        OrganizationMembership otherRole = new OrganizationMembership(
                invitee, organization, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);

        for (OrganizationMembership wrong : List.of(otherUser, otherOrganization, otherRole)) {
            assertThrows(IllegalArgumentException.class, () -> invitation.accept(T0.plusSeconds(10), wrong));
        }

        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertNull(invitation.getMembership());
    }

    // ----- decline --------------------------------------------------------------------------------------------

    @Test
    void declineClosesTheInvitation() {
        Instant now = T0.plusSeconds(90);

        invitation.decline(now);

        assertEquals(InvitationStatus.DECLINED, invitation.getStatus());
        assertEquals(now, invitation.getClosedAt());
        assertNull(invitation.getMembership());
    }

    @Test
    void declineAtOrAfterExpiryIsRefused() {
        assertThrows(InvitationExpiredException.class, () -> invitation.decline(invitation.getExpiresAt()));
        assertThrows(InvitationExpiredException.class,
                () -> invitation.decline(invitation.getExpiresAt().plusSeconds(5)));

        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    @Test
    void declineAfterAnotherOutcomeIsRefused() {
        assertThrows(InvitationNotPendingException.class, () -> accepted().decline(T0.plusSeconds(120)));
        assertThrows(InvitationNotPendingException.class, () -> declined().decline(T0.plusSeconds(120)));
        assertThrows(InvitationNotPendingException.class, () -> cancelled().decline(T0.plusSeconds(120)));
    }

    // ----- cancel ---------------------------------------------------------------------------------------------

    @Test
    void cancelRecordsWhoCancelledAndWhen() {
        Instant now = T0.plusSeconds(300);

        invitation.cancel(now, inviter);

        assertEquals(InvitationStatus.CANCELLED, invitation.getStatus());
        assertEquals(now, invitation.getClosedAt());
        assertSame(inviter, invitation.getCancelledBy());
    }

    @Test
    void cancelIsAllowedAfterExpiryWhileStillStoredPending() {
        Instant late = invitation.getExpiresAt().plus(Duration.ofDays(1));

        invitation.cancel(late, inviter);

        assertEquals(InvitationStatus.CANCELLED, invitation.getStatus());
        assertEquals(late, invitation.getClosedAt());
    }

    @Test
    void cancelAfterAnotherOutcomeIsRefused() {
        assertThrows(InvitationNotPendingException.class, () -> accepted().cancel(T0.plusSeconds(120), inviter));
        assertThrows(InvitationNotPendingException.class, () -> declined().cancel(T0.plusSeconds(120), inviter));
        assertThrows(InvitationNotPendingException.class, () -> cancelled().cancel(T0.plusSeconds(120), inviter));
        assertThrows(InvitationNotPendingException.class, () -> markedExpired().cancel(T0.plus(Duration.ofDays(9)), inviter));
    }

    @Test
    void cancelRequiresWhoCancelled() {
        assertThrows(NullPointerException.class, () -> invitation.cancel(T0.plusSeconds(10), null));
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    // ----- cancel by the system ------------------------------------------------------------------------------

    @Test
    void userCancelStillRecordsTheUserAndIsNotASystemCancellation() {
        invitation.cancel(T0.plusSeconds(300), inviter);

        assertSame(inviter, invitation.getCancelledBy());
        assertFalse(invitation.isCancelledBySystem());
        assertEquals(T0.plusSeconds(300), invitation.getUpdatedAt());
    }

    @Test
    void systemCancelRecordsNoUserAndClosesTheInvitation() {
        Instant now = T0.plusSeconds(300);

        invitation.cancelBySystem(now);

        assertEquals(InvitationStatus.CANCELLED, invitation.getStatus());
        assertEquals(now, invitation.getClosedAt());
        assertEquals(now, invitation.getUpdatedAt());
        assertNull(invitation.getCancelledBy());
        assertNull(invitation.getMembership());
        assertTrue(invitation.isCancelledBySystem());
        assertEquals(InvitationStatus.CANCELLED, invitation.effectiveStatus(now.plus(SEVEN_DAYS.multipliedBy(2))));
    }

    @Test
    void bothCancelPathsLeaveTheOtherFieldsAlone() {
        OrganizationInvitation byUser = fresh();
        OrganizationInvitation bySystem = fresh();
        Instant now = T0.plusSeconds(600);

        byUser.cancel(now, inviter);
        bySystem.cancelBySystem(now);

        for (OrganizationInvitation result : List.of(byUser, bySystem)) {
            assertEquals(InvitationStatus.CANCELLED, result.getStatus());
            assertEquals(now, result.getClosedAt());
            assertEquals(now, result.getUpdatedAt());
            assertEquals(T0, result.getCreatedAt());
            assertEquals(T0, result.getLastSentAt());
            assertEquals(T0.plus(SEVEN_DAYS), result.getExpiresAt());
            assertEquals(1, result.getSendCount());
            assertEquals(OrganizationRole.ORGANIZATION_ADMIN, result.getRole());
            assertSame(inviter, result.getInvitedBy());
        }
    }

    @Test
    void systemCancelIsAllowedAfterExpiryWhileStillStoredPending() {
        Instant late = invitation.getExpiresAt().plus(Duration.ofDays(1));

        invitation.cancelBySystem(late);

        assertEquals(InvitationStatus.CANCELLED, invitation.getStatus());
        assertEquals(late, invitation.getClosedAt());
        assertNull(invitation.getCancelledBy());
    }

    @Test
    void systemCancelAfterAnotherOutcomeIsRefusedAndChangesNothing() {
        assertThrows(InvitationNotPendingException.class, () -> accepted().cancelBySystem(T0.plusSeconds(120)));
        assertThrows(InvitationNotPendingException.class, () -> declined().cancelBySystem(T0.plusSeconds(120)));
        assertThrows(InvitationNotPendingException.class, () -> cancelled().cancelBySystem(T0.plusSeconds(120)));
        assertThrows(InvitationNotPendingException.class,
                () -> markedExpired().cancelBySystem(T0.plus(Duration.ofDays(9))));

        OrganizationInvitation userCancelled = cancelled();
        assertThrows(InvitationNotPendingException.class, () -> userCancelled.cancelBySystem(T0.plusSeconds(500)));
        assertSame(inviter, userCancelled.getCancelledBy());
    }

    @Test
    void aSystemCancelledInvitationIsFinal() {
        invitation.cancelBySystem(T0.plusSeconds(60));

        assertThrows(InvitationNotPendingException.class, () -> invitation.cancelBySystem(T0.plusSeconds(120)));
        assertThrows(InvitationNotPendingException.class, () -> invitation.cancel(T0.plusSeconds(120), inviter));
        assertThrows(InvitationNotPendingException.class, () -> invitation.decline(T0.plusSeconds(120)));
        assertThrows(InvitationNotPendingException.class,
                () -> invitation.accept(T0.plusSeconds(120), membershipFor(invitation)));
        assertThrows(InvitationNotPendingException.class, () -> invitation.resend(T0.plus(ONE_HOUR).plusSeconds(1)));
        assertNull(invitation.getCancelledBy());
    }

    @Test
    void systemCancelRequiresATimeAndLeavesTheInvitationPendingOnFailure() {
        assertThrows(NullPointerException.class, () -> invitation.cancelBySystem(null));
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertNull(invitation.getClosedAt());
        assertFalse(invitation.isCancelledBySystem());
    }

    @Test
    void onlyACancelledInvitationWithoutAUserCountsAsSystemCancelled() {
        assertFalse(fresh().isCancelledBySystem());
        assertFalse(declined().isCancelledBySystem());
        assertFalse(accepted().isCancelledBySystem());
        assertFalse(markedExpired().isCancelledBySystem());
        assertFalse(cancelled().isCancelledBySystem());
    }

    // ----- resend ---------------------------------------------------------------------------------------------

    @Test
    void resendTooSoonIsRefusedAndChangesNothing() {
        Instant almost = T0.plus(ONE_HOUR).minusMillis(1);

        assertThrows(InvitationResendTooSoonException.class, () -> invitation.resend(almost));

        assertEquals(1, invitation.getSendCount());
        assertEquals(T0, invitation.getLastSentAt());
        assertEquals(T0.plus(SEVEN_DAYS), invitation.getExpiresAt());
    }

    @Test
    void resendAfterTheIntervalStartsAFreshExpiryPeriod() {
        Instant now = T0.plus(ONE_HOUR);

        invitation.resend(now);

        assertEquals(2, invitation.getSendCount());
        assertEquals(now, invitation.getLastSentAt());
        assertEquals(now.plus(SEVEN_DAYS), invitation.getExpiresAt());
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertEquals(OrganizationRole.ORGANIZATION_ADMIN, invitation.getRole());
    }

    @Test
    void theResendIntervalRestartsAfterEachSend() {
        invitation.resend(T0.plus(ONE_HOUR));

        assertThrows(InvitationResendTooSoonException.class, () -> invitation.resend(T0.plus(ONE_HOUR).plusSeconds(30)));

        invitation.resend(T0.plus(ONE_HOUR).plus(ONE_HOUR));
        assertEquals(3, invitation.getSendCount());
    }

    @Test
    void resendRenewsAnInvitationThatHasPassedItsExpiry() {
        Instant late = T0.plus(Duration.ofDays(9));
        assertFalse(invitation.isLive(late));

        invitation.resend(late);

        assertTrue(invitation.isLive(late));
        assertEquals(late.plus(SEVEN_DAYS), invitation.getExpiresAt());

        invitation.accept(late.plusSeconds(5), membershipFor(invitation));
        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
    }

    @Test
    void resendAfterAnotherOutcomeIsRefused() {
        Instant later = T0.plus(Duration.ofDays(1));

        assertThrows(InvitationNotPendingException.class, () -> accepted().resend(later));
        assertThrows(InvitationNotPendingException.class, () -> declined().resend(later));
        assertThrows(InvitationNotPendingException.class, () -> cancelled().resend(later));
        assertThrows(InvitationNotPendingException.class, () -> markedExpired().resend(T0.plus(Duration.ofDays(9))));
    }

    // ----- the lazy EXPIRED marker -----------------------------------------------------------------------------

    @Test
    void markExpiredWritesTheMarkerOnlyAfterTheExpiryInstant() {
        Instant expiry = invitation.getExpiresAt();

        assertThrows(IllegalStateException.class, () -> invitation.markExpired(expiry.minusMillis(1)));
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());

        invitation.markExpired(expiry);

        assertEquals(InvitationStatus.EXPIRED, invitation.getStatus());
        assertNull(invitation.getClosedAt());
    }

    @Test
    void markExpiredTwiceOrOnAClosedInvitationIsRefused() {
        OrganizationInvitation expired = markedExpired();

        assertThrows(IllegalStateException.class, () -> expired.markExpired(T0.plus(Duration.ofDays(10))));
        assertThrows(IllegalStateException.class, () -> accepted().markExpired(T0.plus(Duration.ofDays(10))));
    }

    // ----- final states stay final ----------------------------------------------------------------------------------

    @Test
    void noTransitionIsPossibleOutOfAFinalState() {
        Instant later = T0.plus(Duration.ofDays(1));
        List<OrganizationInvitation> closed = List.of(accepted(), declined(), cancelled(), markedExpired());

        for (OrganizationInvitation done : closed) {
            InvitationStatus before = done.getStatus();

            assertThrows(InvitationNotPendingException.class, () -> done.accept(later, membershipFor(done)));
            assertThrows(InvitationNotPendingException.class, () -> done.decline(later));
            assertThrows(InvitationNotPendingException.class, () -> done.cancel(later, inviter));
            assertThrows(InvitationNotPendingException.class, () -> done.resend(later.plus(Duration.ofDays(10))));

            assertEquals(before, done.getStatus());
        }
    }
}
