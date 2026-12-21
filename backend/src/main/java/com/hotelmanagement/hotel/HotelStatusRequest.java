package com.hotelmanagement.hotel;

import jakarta.validation.constraints.NotNull;

public record HotelStatusRequest(@NotNull Boolean active) {}
