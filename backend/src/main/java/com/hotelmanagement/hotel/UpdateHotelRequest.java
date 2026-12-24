package com.hotelmanagement.hotel;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Editing a hotel. {@code name} is required, so the original rename body {@code {"name": "..."}} still works.
 * For every other field: absent or null means "leave as it is", and an empty or blank text clears it.
 * The hotel code can never be changed; an extra "code" field is ignored.
 */
public record UpdateHotelRequest(
        @NotBlank @Size(max = 160) String name,
        @Size(max = 2000) String description,
        @Size(max = 255) String addressLine,
        @Size(max = 100) String city,
        @Size(max = 100) String state,
        @Size(max = 100) String country,
        @Size(max = 20) String postalCode,
        @Size(max = 32) String contactNumber,
        @Email @Size(max = 254) String email) {}
