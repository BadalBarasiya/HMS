package com.hotelmanagement.hotel;

import java.time.Instant;
import java.util.UUID;

public record HotelView(UUID id, UUID organizationId, String name, boolean active, Instant createdAt, Instant updatedAt) {
    public static HotelView from(Hotel hotel) {
        return new HotelView(hotel.getId(), hotel.getOrganization().getId(), hotel.getName(), hotel.isActive(), hotel.getCreatedAt(), hotel.getUpdatedAt());
    }
}
