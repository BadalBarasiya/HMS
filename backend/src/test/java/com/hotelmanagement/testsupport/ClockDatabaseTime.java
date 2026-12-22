package com.hotelmanagement.testsupport;

import com.hotelmanagement.common.DatabaseTime;
import java.time.Clock;
import java.time.Instant;

/** Unit-test stand-in for database time: reads an injectable Clock, so tests control "now" exactly. */
public class ClockDatabaseTime implements DatabaseTime {

    private final Clock clock;

    public ClockDatabaseTime(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Instant now() {
        return clock.instant();
    }
}
