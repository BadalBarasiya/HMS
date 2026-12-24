package com.hotelmanagement.organization;

import com.hotelmanagement.common.NameRequest;
import com.hotelmanagement.user.User;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/organizations")
public class OrganizationController {
    private final OrganizationService service;
    private final OrganizationMembershipService membershipService;

    public OrganizationController(OrganizationService service, OrganizationMembershipService membershipService) {
        this.service = service;
        this.membershipService = membershipService;
    }

    @GetMapping
    public List<OrganizationView> list(@AuthenticationPrincipal User actor) { return service.list(actor.getId()); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrganizationView create(@AuthenticationPrincipal User actor, @Valid @RequestBody NameRequest request) {
        return membershipService.createOrganization(actor.getId(), request.name());
    }
    @PutMapping("/{id}")
    public OrganizationView renameOrganization(@AuthenticationPrincipal User actor, @PathVariable UUID id, @Valid @RequestBody NameRequest request) {
        return service.renameOrganization(actor.getId(), id, request.name());
    }
}
