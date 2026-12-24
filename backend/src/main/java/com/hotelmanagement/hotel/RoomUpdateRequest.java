package com.hotelmanagement.hotel;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Editing a room. Unlike creating one, an edit must say which version of the room it was made from: the
 * {@code version} the client last read in {@link RoomView}. If the room has changed since (another edit, a status
 * change, a retirement), the update is refused with 409 ROOM_VERSION_CONFLICT instead of overwriting that change.
 * There is no default: a request without a version is a 400. The client never sets a version, it only echoes the
 * one it read.
 */
public record RoomUpdateRequest(
        @NotNull Long version,
        @NotNull UUID roomTypeId,
        @NotBlank @Size(max = 20) String roomNumber,
        @Size(max = 50) String floor,
        @Size(max = 1000) String notes) {}
