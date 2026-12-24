package com.hotelmanagement.hotel;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A room as the API returns it. {@code allowedStatusChanges} lists the statuses an owner or admin may move it to
 * right now (empty for an occupied or retired room), so a client never has to guess the transition rules.
 * {@code roomTypeActive} is false when the room's type has been deactivated: the room keeps that type, but it cannot
 * be chosen for a new room or a type change. {@code version} is the room's current version; a room update must send
 * it back (see {@link RoomUpdateRequest}).
 */
public record RoomView(
        UUID id, UUID hotelId, UUID roomTypeId, String roomTypeName, boolean roomTypeActive, String roomNumber, String floor,
        RoomStatus status, boolean active, String notes, List<RoomStatus> allowedStatusChanges, Long version,
        Instant createdAt, Instant updatedAt) {

    /** Reads the lazy room type, so call it inside the service's transaction. */
    public static RoomView from(Room room) {
        List<RoomStatus> allowed = room.isActive()
                ? room.getStatus().manualTargets().stream().sorted().toList()
                : List.of();
        return new RoomView(room.getId(), room.getHotel().getId(), room.getRoomType().getId(),
                room.getRoomType().getName(), room.getRoomType().isActive(), room.getRoomNumber(), room.getFloor(), room.getStatus(),
                room.isActive(), room.getNotes(), allowed, room.getVersion(), room.getCreatedAt(), room.getUpdatedAt());
    }
}
