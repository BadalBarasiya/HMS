package com.hotelmanagement.invitation;

import com.hotelmanagement.organization.OrganizationRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Body of POST /api/organizations/{organizationId}/invitations. The organization comes from the URL and the
 * inviting user from the signed-in principal; any other field a client sends (an organization id, an actor id)
 * is ignored.
 */
public record CreateInvitationRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotNull OrganizationRole role) {}
