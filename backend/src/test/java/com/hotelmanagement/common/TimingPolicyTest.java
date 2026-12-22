package com.hotelmanagement.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Pins the agreed durations so that changing one is a deliberate, reviewed edit. */
class TimingPolicyTest {

    @Test
    void invitationExpiryIsSevenDays() {
        assertEquals(Duration.ofDays(7), TimingPolicy.INVITATION_EXPIRY);
    }

    @Test
    void declineCooldownIsOneHour() {
        assertEquals(Duration.ofHours(1), TimingPolicy.DECLINE_COOLDOWN);
    }

    @Test
    void emailVerificationTokenExpiryIsTwentyFourHours() {
        assertEquals(Duration.ofHours(24), TimingPolicy.EMAIL_VERIFICATION_TOKEN_EXPIRY);
    }

    @Test
    void invitationResendIntervalIsOneHour() {
        assertEquals(Duration.ofHours(1), TimingPolicy.INVITATION_RESEND_INTERVAL);
    }

    @Test
    void emailVerificationResendIntervalIsOneHour() {
        assertEquals(Duration.ofHours(1), TimingPolicy.EMAIL_VERIFICATION_RESEND_INTERVAL);
    }

    @Test
    void theOtherLimitsMatchThePlan() {
        assertEquals(5, TimingPolicy.EMAIL_VERIFICATION_MAX_PER_DAY);
        assertEquals(50, TimingPolicy.MAX_PENDING_INVITATIONS_PER_ORGANIZATION);
    }
}
