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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hotels of an organization. The acting user is always the authenticated principal; the organization comes from
 * the URL. No identity from a request body is used. The paths and the simple {"name"} bodies are the same as
 * before this module existed.
 */
@RestController
@RequestMapping("/api/organizations/{id}/hotels")
public class HotelController {

    private final HotelService service;

    public HotelController(HotelService service) {
        this.service = service;
    }

    @GetMapping
    public List<HotelView> list(@AuthenticationPrincipal User actor, @PathVariable UUID id) {
        return service.list(actor.getId(), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public HotelView create(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @Valid @RequestBody CreateHotelRequest request) {
        return service.create(actor.getId(), id, request);
    }

    @GetMapping("/{hotelId}")
    public HotelView get(@AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId) {
        return service.get(actor.getId(), id, hotelId);
    }

    @PutMapping("/{hotelId}")
    public HotelView update(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @Valid @RequestBody UpdateHotelRequest request) {
        return service.update(actor.getId(), id, hotelId, request);
    }

    @PutMapping("/{hotelId}/status")
    public HotelView changeStatus(
            @AuthenticationPrincipal User actor, @PathVariable UUID id, @PathVariable UUID hotelId,
            @Valid @RequestBody HotelStatusRequest request) {
        return service.changeStatus(actor.getId(), id, hotelId, request.active());
    }
}
