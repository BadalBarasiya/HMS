package com.hotelmanagement.hotel;

import jakarta.persistence.EntityManager;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Bounds how long this transaction may wait for a database lock, so a stuck transaction holding a hotel row makes
 * other writers fail fast (see {@link HotelBusyException}) instead of hanging.
 *
 * <p>PostgreSQL has no per-query lock wait option that Hibernate can pass on, so this sets PostgreSQL's
 * {@code lock_timeout} with {@code set_config('lock_timeout', ..., true)}. The {@code true} makes it local to the
 * current transaction: it ends with the commit or rollback and never touches other transactions or pooled
 * connections' later use. It is only called from {@link HotelLocator#lockForWrite}, so invitation, membership and
 * verification locks are not affected. Within the hotel transaction it also bounds the later lock waits of that same
 * transaction, which is intended.
 *
 * <p>The wait is configurable with {@code hotel.lock-timeout} (for example {@code 5s} or {@code 2500ms});
 * the default is 5 seconds. It must be at least one millisecond, because 0 would mean "wait forever" to PostgreSQL.
 */
@Component
public class HotelLockTimeout {

    public static final Duration DEFAULT = Duration.ofSeconds(5);

    private final EntityManager entityManager;
    private final String setting;

    public HotelLockTimeout(EntityManager entityManager, @Value("${hotel.lock-timeout:5s}") Duration timeout) {
        if (timeout == null || timeout.toMillis() < 1) {
            throw new IllegalArgumentException("hotel.lock-timeout must be at least 1 millisecond");
        }
        this.entityManager = entityManager;
        this.setting = timeout.toMillis() + "ms";
    }

    /** The value given to PostgreSQL, for example {@code 5000ms}. */
    String setting() {
        return setting;
    }

    /** Must be called inside the transaction that is about to take the lock. */
    public void applyToCurrentTransaction() {
        entityManager.createNativeQuery("select set_config('lock_timeout', ?1, true)")
                .setParameter(1, setting)
                .getSingleResult();
    }
}
