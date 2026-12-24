package com.hotelmanagement.hotel;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditEventRepository;
import com.hotelmanagement.audit.AuditSubjectType;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationAccessService;
import com.hotelmanagement.organization.OrganizationRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Hotel operations. Owners and admins of the organization may do all of them; nobody else may do any (see
 * {@link HotelLocator}). Each write and its audit event commit in one transaction.
 *
 * <p>Creating a hotel locks the organization row first, takes the next hotel code number from it and saves the
 * hotel in the same transaction, so two simultaneous creations cannot receive the same code and a failed creation
 * uses no number. Editing and activating lock the hotel row; deactivating is refused while any room is occupied.
 */
@Service
@Transactional(readOnly = true)
public class HotelService {

    private final OrganizationRepository organizations;
    private final HotelRepository hotels;
    private final RoomRepository rooms;
    private final RoomTypeRepository roomTypes;
    private final AuditEventRepository audits;
    private final OrganizationAccessService access;
    private final HotelLocator locator;

    public HotelService(
            OrganizationRepository organizations, HotelRepository hotels, RoomRepository rooms,
            RoomTypeRepository roomTypes, AuditEventRepository audits,
            OrganizationAccessService access, HotelLocator locator) {
        this.organizations = organizations;
        this.hotels = hotels;
        this.rooms = rooms;
        this.roomTypes = roomTypes;
        this.audits = audits;
        this.access = access;
        this.locator = locator;
    }

    public List<HotelView> list(UUID actorId, UUID organizationId) {
        access.requireHotelManager(actorId, organizationId);
        Map<UUID, List<RoomRepository.HotelRoomCount>> roomCounts = new HashMap<>();
        for (RoomRepository.HotelRoomCount count : rooms.countByOrganization(organizationId)) {
            roomCounts.computeIfAbsent(count.getHotelId(), id -> new ArrayList<>()).add(count);
        }
        Map<UUID, Long> typeCounts = new HashMap<>();
        for (RoomTypeRepository.HotelTypeCount count : roomTypes.countActiveByOrganization(organizationId)) {
            typeCounts.put(count.getHotelId(), count.getTotal());
        }
        return hotels.findByOrganizationIdOrderByName(organizationId).stream()
                .map(hotel -> HotelView.from(hotel, HotelRoomStats.of(
                        roomCounts.getOrDefault(hotel.getId(), List.of()), typeCounts.getOrDefault(hotel.getId(), 0L))))
                .toList();
    }

    public HotelView get(UUID actorId, UUID organizationId, UUID hotelId) {
        return viewOf(locator.forRead(actorId, organizationId, hotelId));
    }

    @Transactional
    public HotelView create(UUID actorId, UUID organizationId, CreateHotelRequest request) {
        access.requireHotelManager(actorId, organizationId);
        String name = requireName(request.name());
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));
        String code = Hotel.codeFor(organization.nextHotelCodeNumber());

        Hotel hotel = new Hotel(organization, code, name);
        hotel.changeDetails(
                clean(request.description()), clean(request.addressLine()), clean(request.city()),
                clean(request.state()), clean(request.country()), clean(request.postalCode()),
                clean(request.contactNumber()), clean(request.email()));
        hotels.save(hotel);
        audits.save(AuditEvent.of(Instant.now(), actorId, AuditAction.HOTEL_CREATED, organizationId,
                AuditSubjectType.HOTEL, hotel.getId(), Map.of("code", code)));
        return viewOf(hotel);
    }

    @Transactional
    public HotelView update(UUID actorId, UUID organizationId, UUID hotelId, UpdateHotelRequest request) {
        Hotel hotel = locator.lockForWrite(actorId, organizationId, hotelId, false);
        String name = requireName(request.name());

        List<String> changed = new ArrayList<>();
        if (!name.equals(hotel.getName())) {
            changed.add("name");
        }
        String description = merge(request.description(), hotel.getDescription(), "description", changed);
        String addressLine = merge(request.addressLine(), hotel.getAddressLine(), "addressLine", changed);
        String city = merge(request.city(), hotel.getCity(), "city", changed);
        String state = merge(request.state(), hotel.getState(), "state", changed);
        String country = merge(request.country(), hotel.getCountry(), "country", changed);
        String postalCode = merge(request.postalCode(), hotel.getPostalCode(), "postalCode", changed);
        String contactNumber = merge(request.contactNumber(), hotel.getContactNumber(), "contactNumber", changed);
        String email = merge(request.email(), hotel.getEmail(), "email", changed);

        if (!changed.isEmpty()) {
            hotel.rename(name);
            hotel.changeDetails(description, addressLine, city, state, country, postalCode, contactNumber, email);
            // Only which fields changed is recorded, never their values (they include contact details).
            audits.save(AuditEvent.of(Instant.now(), actorId, AuditAction.HOTEL_UPDATED, organizationId,
                    AuditSubjectType.HOTEL, hotel.getId(), Map.of("fields", String.join(",", changed))));
        }
        return viewOf(hotel);
    }

    /**
     * Activates or deactivates a hotel. Deactivation is refused with 409 HOTEL_HAS_OCCUPIED_ROOMS while any room is
     * OCCUPIED. The hotel row is locked first, so no room can become occupied between the check and the change.
     * Asking for the state the hotel is already in changes nothing and records nothing.
     */
    @Transactional
    public HotelView changeStatus(UUID actorId, UUID organizationId, UUID hotelId, boolean active) {
        Hotel hotel = locator.lockForWrite(actorId, organizationId, hotelId, false);
        if (hotel.isActive() != active) {
            if (!active && rooms.existsByHotelIdAndStatus(hotelId, RoomStatus.OCCUPIED)) {
                throw HotelConflictException.hotelHasOccupiedRooms();
            }
            hotel.changeStatus(active);
            audits.save(AuditEvent.of(Instant.now(), actorId,
                    active ? AuditAction.HOTEL_ACTIVATED : AuditAction.HOTEL_DEACTIVATED, organizationId,
                    AuditSubjectType.HOTEL, hotel.getId(), Map.of("code", hotel.getCode())));
        }
        return viewOf(hotel);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private HotelView viewOf(Hotel hotel) {
        return HotelView.from(hotel,
                HotelRoomStats.of(rooms.countByHotel(hotel.getId()), roomTypes.countByHotelIdAndActiveTrue(hotel.getId())));
    }

    private static String requireName(String name) {
        String stripped = HotelText.strip(name);
        if (stripped == null || stripped.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "name: must not be blank");
        }
        return stripped;
    }

    /** Stripped text, or null when blank (an optional detail that is cleared or left empty). */
    private static String clean(String value) {
        return HotelText.stripToNull(value);
    }

    /** Null means "leave unchanged"; anything else replaces the value (blank clears it). Records what changed. */
    private static String merge(String requested, String current, String field, List<String> changed) {
        if (requested == null) {
            return current;
        }
        String next = clean(requested);
        if (!java.util.Objects.equals(next, current)) {
            changed.add(field);
        }
        return next;
    }
}
