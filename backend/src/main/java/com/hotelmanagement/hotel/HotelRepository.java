package com.hotelmanagement.hotel;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HotelRepository extends JpaRepository<Hotel, UUID> {
    List<Hotel> findByOrganizationIdOrderByName(UUID organizationId);
    Optional<Hotel> findByIdAndOrganizationId(UUID id, UUID organizationId);
}
