package com.hotelmanagement.auth.verification;

import com.hotelmanagement.common.TimingPolicy;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * The resend rules, as pure functions of "now" and the user's earlier tokens, so they can be tested without a
 * database. Rules: at most one email per {@link TimingPolicy#EMAIL_VERIFICATION_RESEND_INTERVAL} (the email sent at
 * registration counts), and at most {@link TimingPolicy#EMAIL_VERIFICATION_MAX_PER_DAY} in any 24 hours.
 */
final class VerificationSendPolicy {

    static final Duration DAILY_WINDOW = Duration.ofHours(24);

    private VerificationSendPolicy() {}

    /** Start of the 24-hour window that the daily count looks at. */
    static Instant windowStart(Instant now) {
        return now.minus(DAILY_WINDOW);
    }

    /**
     * @param lastIssuedAt   when the user's newest token was issued, if any
     * @param countInWindow  tokens issued in the last 24 hours
     * @param oldestInWindow when the oldest of those was issued, if any
     * @return how long the user must wait, or empty if sending is allowed now
     */
    static Optional<Duration> waitRequired(
            Instant now, Optional<Instant> lastIssuedAt, long countInWindow, Optional<Instant> oldestInWindow) {
        Duration wait = Duration.ZERO;
        if (lastIssuedAt.isPresent()) {
            Duration intervalLeft =
                    Duration.between(now, lastIssuedAt.get().plus(TimingPolicy.EMAIL_VERIFICATION_RESEND_INTERVAL));
            if (intervalLeft.compareTo(wait) > 0) {
                wait = intervalLeft;
            }
        }
        if (countInWindow >= TimingPolicy.EMAIL_VERIFICATION_MAX_PER_DAY && oldestInWindow.isPresent()) {
            Duration dailyLeft = Duration.between(now, oldestInWindow.get().plus(DAILY_WINDOW));
            if (dailyLeft.compareTo(wait) > 0) {
                wait = dailyLeft;
            }
        }
        return wait.isZero() || wait.isNegative() ? Optional.empty() : Optional.of(wait);
    }
}
