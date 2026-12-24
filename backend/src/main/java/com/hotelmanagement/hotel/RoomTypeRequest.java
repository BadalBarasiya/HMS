package com.hotelmanagement.hotel;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Creating or editing a room type. On edit, the whole definition is replaced, including the bed list (atomically).
 * The number of beds and the guest limit are independent: {@code maxGuests} is not derived from the beds.
 */
public record RoomTypeRequest(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 60) String category,
        @Size(max = 1000) String description,
        @NotNull @Min(1) @Max(50) Integer maxGuests,
        @Size(max = 50) List<@NotBlank @Size(max = 100) String> amenities,
        @NotEmpty @Size(max = 10) List<@Valid @NotNull BedRequest> beds) {

    /** One kind of bed in the room, for example DOUBLE x 1 or a custom SOFA_BED x 1. */
    public record BedRequest(
            @NotBlank @Size(max = 40) String bedType,
            @NotNull @Min(1) @Max(20) Integer quantity) {}
}
