package com.hotelmanagement.hotel;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Creating a room (editing uses {@link RoomUpdateRequest}, which also carries the version). The room number is free text chosen by the hotel and is never generated. The floor
 * is an optional free-text label. A new room always starts AVAILABLE; status has its own endpoint.
 */
public record RoomRequest(
        @NotNull UUID roomTypeId,
        @NotBlank @Size(max = 20) String roomNumber,
        @Size(max = 50) String floor,
        @Size(max = 1000) String notes) {}
