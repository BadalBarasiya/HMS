package com.hotelmanagement.hotel;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditEventRepository;
import com.hotelmanagement.audit.AuditSubjectType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Room types of a hotel: custom, editable and deactivatable, never deleted. Owners and admins only, through
 * {@link HotelLocator}. Every write locks the hotel row and requires an active hotel; the type is always looked up
 * inside the hotel from the URL, so another hotel's type is a 404. Each write and its audit event share one
 * transaction.
 */
@Service
@Transactional(readOnly = true)
public class RoomTypeService {

    private static final Pattern BED_TYPE = Pattern.compile("^[A-Z][A-Z0-9_]{0,39}$");
    private static final Pattern BED_SEPARATORS = Pattern.compile("[\\s-]+");

    private final RoomTypeRepository roomTypes;
    private final AuditEventRepository audits;
    private final HotelLocator locator;

    public RoomTypeService(RoomTypeRepository roomTypes, AuditEventRepository audits, HotelLocator locator) {
        this.roomTypes = roomTypes;
        this.audits = audits;
        this.locator = locator;
    }

    /** All room types of the hotel by name, or only the active or inactive ones when {@code active} is given. */
    public List<RoomTypeView> list(UUID actorId, UUID organizationId, UUID hotelId, Boolean active) {
        locator.forRead(actorId, organizationId, hotelId);
        return roomTypes.findByHotelIdOrderByName(hotelId).stream()
                .filter(type -> active == null || type.isActive() == active)
                .map(RoomTypeView::from)
                .toList();
    }

    public RoomTypeView get(UUID actorId, UUID organizationId, UUID hotelId, UUID roomTypeId) {
        locator.forRead(actorId, organizationId, hotelId);
        return RoomTypeView.from(find(hotelId, roomTypeId));
    }

    @Transactional
    public RoomTypeView create(UUID actorId, UUID organizationId, UUID hotelId, RoomTypeRequest request) {
        Hotel hotel = locator.lockForWrite(actorId, organizationId, hotelId, true);
        Definition definition = Definition.of(request);
        if (roomTypes.existsByHotelAndName(hotelId, definition.name())) {
            throw HotelConflictException.roomTypeNameExists();
        }
        RoomType type = new RoomType(hotel, definition.name());
        type.define(definition.name(), definition.category(), definition.description(), definition.maxGuests(),
                definition.amenities(), definition.beds());
        roomTypes.save(type);
        audit(actorId, organizationId, hotelId, AuditAction.ROOM_TYPE_CREATED, type);
        return RoomTypeView.from(type);
    }

    /** Replaces the whole definition, including the bed list, in one transaction. */
    @Transactional
    public RoomTypeView update(
            UUID actorId, UUID organizationId, UUID hotelId, UUID roomTypeId, RoomTypeRequest request) {
        locator.lockForWrite(actorId, organizationId, hotelId, true);
        RoomType type = find(hotelId, roomTypeId);
        Definition definition = Definition.of(request);
        if (roomTypes.existsByHotelAndNameExcluding(hotelId, definition.name(), roomTypeId)) {
            throw HotelConflictException.roomTypeNameExists();
        }
        type.define(definition.name(), definition.category(), definition.description(), definition.maxGuests(),
                definition.amenities(), definition.beds());
        audit(actorId, organizationId, hotelId, AuditAction.ROOM_TYPE_UPDATED, type);
        return RoomTypeView.from(type);
    }

    /**
     * Deactivating keeps the type and every room that uses it. An inactive type cannot be chosen for a new room or
     * given to an existing one. Asking for the current state changes nothing and records nothing.
     */
    @Transactional
    public RoomTypeView changeActive(
            UUID actorId, UUID organizationId, UUID hotelId, UUID roomTypeId, boolean active) {
        locator.lockForWrite(actorId, organizationId, hotelId, true);
        RoomType type = find(hotelId, roomTypeId);
        if (type.isActive() != active) {
            type.changeStatus(active);
            audit(actorId, organizationId, hotelId,
                    active ? AuditAction.ROOM_TYPE_ACTIVATED : AuditAction.ROOM_TYPE_DEACTIVATED, type);
        }
        return RoomTypeView.from(type);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private RoomType find(UUID hotelId, UUID roomTypeId) {
        return roomTypes.findByIdAndHotelId(roomTypeId, hotelId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Room type not found"));
    }

    private void audit(UUID actorId, UUID organizationId, UUID hotelId, AuditAction action, RoomType type) {
        audits.save(AuditEvent.of(Instant.now(), actorId, action, organizationId, AuditSubjectType.ROOM_TYPE,
                type.getId(), Map.of("hotelId", hotelId.toString())));
    }

    /** "double bed", "Double-Bed" and "DOUBLE_BED" are the same bed type: DOUBLE_BED. Returns null if it is not valid. */
    static String normalizeBedType(String raw) {
        String stripped = HotelText.strip(raw);
        if (stripped == null || stripped.isEmpty()) {
            return null;
        }
        String code = BED_SEPARATORS.matcher(stripped).replaceAll("_").toUpperCase(Locale.ROOT);
        return BED_TYPE.matcher(code).matches() ? code : null;
    }

    /** A validated, normalized room type definition. Anything wrong is a 400 with a clear message. */
    record Definition(
            String name, String category, String description, int maxGuests,
            List<String> amenities, Map<String, Integer> beds) {

        static Definition of(RoomTypeRequest request) {
            String name = HotelText.strip(request.name());
            if (name == null || name.isEmpty()) {
                throw bad("name: must not be blank");
            }

            List<String> amenities = new ArrayList<>();
            if (request.amenities() != null) {
                for (String raw : request.amenities()) {
                    String amenity = HotelText.strip(raw);
                    if (amenity == null || amenity.isEmpty()) {
                        throw bad("amenities: must not contain blank entries");
                    }
                    boolean duplicate = amenities.stream().anyMatch(existing -> existing.equalsIgnoreCase(amenity));
                    if (!duplicate) {
                        amenities.add(amenity);
                    }
                }
            }

            Map<String, Integer> beds = new LinkedHashMap<>();
            for (RoomTypeRequest.BedRequest bed : request.beds()) {
                String code = normalizeBedType(bed.bedType());
                if (code == null) {
                    throw bad("beds: bed type must start with a letter and use only letters, digits, spaces, "
                            + "hyphens or underscores (up to 40 characters)");
                }
                if (beds.put(code, bed.quantity()) != null) {
                    throw bad("beds: each bed type may be listed only once");
                }
            }

            return new Definition(name, HotelText.stripToNull(request.category()),
                    HotelText.stripToNull(request.description()), request.maxGuests(), amenities, beds);
        }

        private static ResponseStatusException bad(String message) {
            return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }
}
