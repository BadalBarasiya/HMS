package com.hotelmanagement.hotel;

import java.time.Instant;
import java.util.UUID;

/**
 * A hotel as the API returns it. {@code active} is kept for existing clients; {@code status} says the same as
 * ACTIVE or INACTIVE. {@code roomStats} is null where the counts were not loaded.
 */
public record HotelView(
        UUID id, UUID organizationId, String code, String name, String status, boolean active,
        String description, String addressLine, String city, String state, String country,
        String postalCode, String contactNumber, String email,
        HotelRoomStats roomStats, Instant createdAt, Instant updatedAt) {

    public static HotelView from(Hotel hotel) {
        return from(hotel, null);
    }

    public static HotelView from(Hotel hotel, HotelRoomStats roomStats) {
        return new HotelView(hotel.getId(), hotel.getOrganization().getId(), hotel.getCode(), hotel.getName(),
                hotel.isActive() ? "ACTIVE" : "INACTIVE", hotel.isActive(),
                hotel.getDescription(), hotel.getAddressLine(), hotel.getCity(), hotel.getState(), hotel.getCountry(),
                hotel.getPostalCode(), hotel.getContactNumber(), hotel.getEmail(),
                roomStats, hotel.getCreatedAt(), hotel.getUpdatedAt());
    }
}
