package com.hotelmanagement.organization;

import com.hotelmanagement.common.NameRequest;
import com.hotelmanagement.hotel.HotelView;
import com.hotelmanagement.hotel.HotelStatusRequest;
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
    @GetMapping("/{id}/hotels")
    public List<HotelView> hotels(@AuthenticationPrincipal User actor, @PathVariable UUID id) {
        return service.listHotels(actor.getId(), id);
    }

    @PostMapping("/{id}/hotels")
    @ResponseStatus(HttpStatus.CREATED)
    public HotelView createHotel(@AuthenticationPrincipal User actor, @PathVariable UUID id, @Valid @RequestBody NameRequest request) {
        return service.createHotel(actor.getId(), id, request.name());
    }
    @PutMapping("/{id}")
    public OrganizationView renameOrganization(@AuthenticationPrincipal User actor, @PathVariable UUID id, @Valid @RequestBody NameRequest request) {
        return service.renameOrganization(actor.getId(), id, request.name());
    }
    @PutMapping("/{id}/hotels/{hotelId}")
    public HotelView renameHotel(@AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId, @Valid @RequestBody NameRequest request) {
        return service.renameHotel(actor.getId(), id, hotelId, request.name());
    }
    @GetMapping("/{id}/hotels/{hotelId}")
    public HotelView hotel(@AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId) {
        return service.getHotel(actor.getId(), id, hotelId);
    }
    @PutMapping("/{id}/hotels/{hotelId}/status")
    public HotelView hotelStatus(@AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId, @Valid @RequestBody HotelStatusRequest request) {
        return service.changeHotelStatus(actor.getId(), id, hotelId, request.active());
    }
}
