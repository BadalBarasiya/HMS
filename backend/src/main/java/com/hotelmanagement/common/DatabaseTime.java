package com.hotelmanagement.common;

import java.time.Instant;

/**
 * The time that decides whether something has expired or is rate limited. In production it is PostgreSQL's time,
 * so every application instance agrees with the database that stores and compares the timestamps, whatever
 * their own clocks say. Unit tests supply a controllable implementation backed by an injectable Clock.
 */
public interface DatabaseTime {

    /** The current wall-clock time, read at the moment of the call (not frozen at the start of a transaction). */
    Instant now();
}
