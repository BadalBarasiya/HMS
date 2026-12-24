package com.hotelmanagement.hotel;

import jakarta.validation.constraints.NotNull;

/** Activating or deactivating a room type or a room. */
public record ActiveRequest(@NotNull Boolean active) {}
