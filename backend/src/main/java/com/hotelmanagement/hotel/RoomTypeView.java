package com.hotelmanagement.hotel;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public record RoomTypeView(
        UUID id, UUID hotelId, String name, String category, String description, int maxGuests,
        List<String> amenities, List<Bed> beds, boolean active, Instant createdAt, Instant updatedAt) {

    public record Bed(String bedType, int quantity) {}

    /** Reads the lazy bed collection, so call it inside the service's transaction. */
    public static RoomTypeView from(RoomType type) {
        List<Bed> beds = type.getBeds().entrySet().stream()
                .map(entry -> new Bed(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparing(Bed::bedType))
                .toList();
        return new RoomTypeView(type.getId(), type.getHotel().getId(), type.getName(), type.getCategory(),
                type.getDescription(), type.getMaxGuests(), type.getAmenities(), beds, type.isActive(),
                type.getCreatedAt(), type.getUpdatedAt());
    }
}
