package com.hotelmanagement.hotel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class HotelLockTimeoutTest {

    private final EntityManager entityManager = mock(EntityManager.class);
    private final Query query = mock(Query.class);

    private HotelLockTimeout timeoutOf(Duration duration) {
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(1, duration.toMillis() + "ms")).thenReturn(query);
        return new HotelLockTimeout(entityManager, duration);
    }

    @Test
    void theDefaultIsFiveSeconds() {
        assertEquals(Duration.ofSeconds(5), HotelLockTimeout.DEFAULT);
        assertEquals("5000ms", new HotelLockTimeout(entityManager, HotelLockTimeout.DEFAULT).setting());
    }

    @Test
    void itSetsPostgresLockTimeoutLocalToTheTransaction() {
        HotelLockTimeout timeout = timeoutOf(Duration.ofMillis(2500));

        timeout.applyToCurrentTransaction();

        // The third argument of set_config is true: the setting ends with the transaction.
        verify(entityManager).createNativeQuery("select set_config('lock_timeout', ?1, true)");
        verify(query).setParameter(1, "2500ms");
        verify(query).getSingleResult();
    }

    @Test
    void aTimeoutBelowOneMillisecondIsRejectedBecauseZeroMeansWaitForeverToPostgres() {
        assertThrows(IllegalArgumentException.class, () -> new HotelLockTimeout(entityManager, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new HotelLockTimeout(entityManager, Duration.ofNanos(500_000)));
        assertThrows(IllegalArgumentException.class, () -> new HotelLockTimeout(entityManager, Duration.ofSeconds(-1)));
        assertThrows(IllegalArgumentException.class, () -> new HotelLockTimeout(entityManager, null));
    }
}
