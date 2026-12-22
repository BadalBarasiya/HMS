package com.hotelmanagement.common;

import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Asks PostgreSQL for {@code clock_timestamp()}: the real wall-clock time at the moment of the call.
 *
 * <p>It is deliberately not CURRENT_TIMESTAMP / now(), which PostgreSQL freezes at the start of the transaction.
 * A transaction that waits for a row lock would then act on a time from before the wait. Callers read this AFTER
 * acquiring the locks they need, so the value reflects when the decision is really made.
 */
@Component
public class PostgresDatabaseTime implements DatabaseTime {

    private final JdbcTemplate jdbc;

    public PostgresDatabaseTime(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Instant now() {
        OffsetDateTime now = jdbc.queryForObject("select clock_timestamp()", OffsetDateTime.class);
        if (now == null) {
            throw new IllegalStateException("The database returned no current time");
        }
        return now.toInstant();
    }
}
