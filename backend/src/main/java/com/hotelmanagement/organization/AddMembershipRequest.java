package com.hotelmanagement.organization;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record AddMembershipRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotNull OrganizationRole role) {}
