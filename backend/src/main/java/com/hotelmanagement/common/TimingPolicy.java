package com.hotelmanagement.common;

import java.time.Duration;

/**
 * The agreed durations and limits for invitations and email verification, in one place.
 * Changing a value here changes behavior everywhere; a unit test pins the agreed values.
 */
public final class TimingPolicy {

    /** How long an invitation can be accepted after it is sent or resent. */
    public static final Duration INVITATION_EXPIRY = Duration.ofDays(7);

    /** After a user declines, the same organization must wait this long before inviting them again. */
    public static final Duration DECLINE_COOLDOWN = Duration.ofHours(1);

    /** Minimum time between two sends (the first send counts) of the same invitation. */
    public static final Duration INVITATION_RESEND_INTERVAL = Duration.ofHours(1);

    /** How long an email verification token stays valid. */
    public static final Duration EMAIL_VERIFICATION_TOKEN_EXPIRY = Duration.ofHours(24);

    /** Minimum time between two verification emails for one user (the registration email counts as the first). */
    public static final Duration EMAIL_VERIFICATION_RESEND_INTERVAL = Duration.ofHours(1);

    /** Verification emails one user may request within any 24 hours. */
    public static final int EMAIL_VERIFICATION_MAX_PER_DAY = 5;

    /** Live (pending, unexpired) invitations one organization may have at the same time. */
    public static final int MAX_PENDING_INVITATIONS_PER_ORGANIZATION = 50;

    private TimingPolicy() {}
}
