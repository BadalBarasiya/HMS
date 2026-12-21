package com.hotelmanagement.organization;

import com.hotelmanagement.user.User;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/organizations/{organizationId}/memberships")
public class OrganizationMembershipController {

    private final OrganizationMembershipService service;

    public OrganizationMembershipController(OrganizationMembershipService service) {
        this.service = service;
    }

    @GetMapping
    public List<OrganizationMembershipView> list(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId) {
        return service.list(actor.getId(), organizationId);
    }

    @GetMapping("/{membershipId}")
    public OrganizationMembershipView get(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId,
            @PathVariable UUID membershipId) {
        return service.get(actor.getId(), organizationId, membershipId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrganizationMembershipView add(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId,
            @Valid @RequestBody AddMembershipRequest request) {
        return service.add(actor.getId(), organizationId, request.email(), request.role());
    }

    @PutMapping("/{membershipId}/role")
    public OrganizationMembershipView changeRole(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId,
            @PathVariable UUID membershipId,
            @Valid @RequestBody UpdateMembershipRoleRequest request) {
        return service.changeRole(actor.getId(), organizationId, membershipId, request.role());
    }

    @PutMapping("/{membershipId}/status")
    public OrganizationMembershipView changeStatus(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId,
            @PathVariable UUID membershipId,
            @Valid @RequestBody UpdateMembershipStatusRequest request) {
        return service.changeStatus(actor.getId(), organizationId, membershipId, request.status());
    }

    @DeleteMapping("/{membershipId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId,
            @PathVariable UUID membershipId) {
        service.remove(actor.getId(), organizationId, membershipId);
    }
}
