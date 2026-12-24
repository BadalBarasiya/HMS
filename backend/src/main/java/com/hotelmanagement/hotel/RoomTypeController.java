package com.hotelmanagement.hotel;

import com.hotelmanagement.user.User;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Room types of a hotel. There is no delete: a room type is deactivated instead. */
@RestController
@RequestMapping("/api/organizations/{id}/hotels/{hotelId}/room-types")
public class RoomTypeController {

    private final RoomTypeService service;

    public RoomTypeController(RoomTypeService service) {
        this.service = service;
    }

    @GetMapping
    public List<RoomTypeView> list(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @RequestParam(required = false) Boolean active) {
        return service.list(actor.getId(), id, hotelId, active);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RoomTypeView create(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @Valid @RequestBody RoomTypeRequest request) {
        return service.create(actor.getId(), id, hotelId, request);
    }

    @GetMapping("/{roomTypeId}")
    public RoomTypeView get(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @PathVariable UUID roomTypeId) {
        return service.get(actor.getId(), id, hotelId, roomTypeId);
    }

    @PutMapping("/{roomTypeId}")
    public RoomTypeView update(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @PathVariable UUID roomTypeId, @Valid @RequestBody RoomTypeRequest request) {
        return service.update(actor.getId(), id, hotelId, roomTypeId, request);
    }

    @PutMapping("/{roomTypeId}/active")
    public RoomTypeView changeActive(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @PathVariable UUID roomTypeId, @Valid @RequestBody ActiveRequest request) {
        return service.changeActive(actor.getId(), id, hotelId, roomTypeId, request.active());
    }
}
