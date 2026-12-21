package com.hotelmanagement.organization;

import jakarta.validation.constraints.NotNull;

public record UpdateMembershipStatusRequest(@NotNull MembershipStatus status) {}
