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

/** Rooms of a hotel. There is no delete: a room is retired (deactivated) instead. */
@RestController
@RequestMapping("/api/organizations/{id}/hotels/{hotelId}/rooms")
public class RoomController {

    private final RoomService service;

    public RoomController(RoomService service) {
        this.service = service;
    }

    @GetMapping
    public List<RoomView> list(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @RequestParam(required = false) UUID roomTypeId,
            @RequestParam(required = false) String floor,
            @RequestParam(defaultValue = "false") boolean noFloor,
            @RequestParam(required = false) RoomStatus status,
            @RequestParam(required = false) Boolean active) {
        return service.list(actor.getId(), id, hotelId, roomTypeId, floor, noFloor, status, active);
    }

    @GetMapping("/summary")
    public RoomSummaryView summary(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId) {
        return service.summary(actor.getId(), id, hotelId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RoomView create(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @Valid @RequestBody RoomRequest request) {
        return service.create(actor.getId(), id, hotelId, request);
    }

    @GetMapping("/{roomId}")
    public RoomView get(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @PathVariable UUID roomId) {
        return service.get(actor.getId(), id, hotelId, roomId);
    }

    @PutMapping("/{roomId}")
    public RoomView update(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @PathVariable UUID roomId, @Valid @RequestBody RoomUpdateRequest request) {
        return service.update(actor.getId(), id, hotelId, roomId, request);
    }

    @PutMapping("/{roomId}/active")
    public RoomView changeActive(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @PathVariable UUID roomId, @Valid @RequestBody ActiveRequest request) {
        return service.changeActive(actor.getId(), id, hotelId, roomId, request.active());
    }

    @PutMapping("/{roomId}/status")
    public RoomView changeStatus(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @PathVariable UUID roomId, @Valid @RequestBody RoomStatusRequest request) {
        return service.changeStatus(actor.getId(), id, hotelId, roomId, request.status());
    }
}
