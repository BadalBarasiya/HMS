package com.hotelmanagement.hotel;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface HotelRepository extends JpaRepository<Hotel, UUID> {
    List<Hotel> findByOrganizationIdOrderByName(UUID organizationId);
    Optional<Hotel> findByIdAndOrganizationId(UUID id, UUID organizationId);

    /**
     * The hotel with a row lock, still scoped to its organization. Hotel deactivation and any future check-in
     * take this lock first, so "deactivate while a room is being checked in" cannot interleave.
     * Lock order everywhere: organization row first, then hotel row.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from Hotel h where h.id = :id and h.organization.id = :organizationId")
    Optional<Hotel> findByIdAndOrganizationIdForUpdate(
            @Param("id") UUID id, @Param("organizationId") UUID organizationId);
}
