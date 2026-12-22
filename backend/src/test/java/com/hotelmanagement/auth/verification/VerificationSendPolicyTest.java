package com.hotelmanagement.auth.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class VerificationSendPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");

    private static Optional<Duration> check(Optional<Instant> last, long count, Optional<Instant> oldest) {
        return VerificationSendPolicy.waitRequired(NOW, last, count, oldest);
    }

    @Test
    void firstEmailIsAllowed() {
        assertTrue(check(Optional.empty(), 0, Optional.empty()).isEmpty());
    }

    @Test
    void secondEmailWithinAnHourMustWaitTheRest() {
        Instant last = NOW.minus(Duration.ofMinutes(20));
        assertEquals(Optional.of(Duration.ofMinutes(40)), check(Optional.of(last), 1, Optional.of(last)));
    }

    @Test
    void justUnderAnHourIsStillBlocked() {
        Instant last = NOW.minus(Duration.ofHours(1)).plusMillis(1);
        assertEquals(Optional.of(Duration.ofMillis(1)), check(Optional.of(last), 1, Optional.of(last)));
    }

    @Test
    void exactlyAnHourLaterIsAllowed() {
        Instant last = NOW.minus(Duration.ofHours(1));
        assertTrue(check(Optional.of(last), 1, Optional.of(last)).isEmpty());
    }

    @Test
    void fourEmailsInADayStillAllowAFifth() {
        Instant last = NOW.minus(Duration.ofHours(2));
        assertTrue(check(Optional.of(last), 4, Optional.of(NOW.minus(Duration.ofHours(10)))).isEmpty());
    }

    @Test
    void fiveEmailsInADayBlockASixthUntilTheOldestAgesOut() {
        Instant last = NOW.minus(Duration.ofHours(2));
        Instant oldest = NOW.minus(Duration.ofHours(20));
        assertEquals(Optional.of(Duration.ofHours(4)), check(Optional.of(last), 5, Optional.of(oldest)));
    }

    @Test
    void theLongerOfTheTwoWaitsApplies() {
        Instant last = NOW.minus(Duration.ofMinutes(5));          // hourly rule: 55 minutes left
        Instant oldest = NOW.minus(Duration.ofHours(23));        // daily rule: 1 hour left
        assertEquals(Optional.of(Duration.ofHours(1)), check(Optional.of(last), 5, Optional.of(oldest)));
    }

    @Test
    void theWindowIsTheLastTwentyFourHours() {
        assertEquals(NOW.minus(Duration.ofHours(24)), VerificationSendPolicy.windowStart(NOW));
    }
}
