package com.hotelmanagement.organization;

import jakarta.validation.constraints.NotNull;

public record UpdateMembershipRoleRequest(@NotNull OrganizationRole role) {}
