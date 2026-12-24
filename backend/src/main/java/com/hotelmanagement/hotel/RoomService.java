package com.hotelmanagement.hotel;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditEventRepository;
import com.hotelmanagement.audit.AuditSubjectType;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Individual rooms of a hotel. Owners and admins only, through {@link HotelLocator}. Every write locks the hotel
 * row (the same lock hotel deactivation and a future check-in take) and requires an active hotel. A room and its
 * room type are always looked up inside the hotel from the URL; the database also refuses a room whose type
 * belongs to another hotel.
 *
 * <p>An edit must carry the room version the client read; a different (stale or missing) version is refused with
 * 409 ROOM_VERSION_CONFLICT. The check runs after the hotel lock is taken and in the same transaction as the update,
 * so nothing can change the room between the check and the write. The JPA {@code @Version} column stays on as a
 * second safeguard (a conflict it detects is reported as CONCURRENT_MODIFICATION).
 *
 * <p>Rooms are never deleted. A retired (inactive) room keeps its row and number, is read-only, and cannot change
 * status. A room that is OCCUPIED cannot be retired and cannot change room type. Status moves follow
 * {@link RoomStatus}: only AVAILABLE, DIRTY and MAINTENANCE can be switched among each other through the API.
 * Each write and its audit event share one transaction.
 */
@Service
@Transactional(readOnly = true)
public class RoomService {

    private static final int ROOM_NUMBER_MAX = 20;
    private static final int FLOOR_MAX = 50;
    private static final int NOTES_MAX = 1000;

    private final RoomRepository rooms;
    private final RoomTypeRepository roomTypes;
    private final AuditEventRepository audits;
    private final HotelLocator locator;

    public RoomService(
            RoomRepository rooms, RoomTypeRepository roomTypes, AuditEventRepository audits, HotelLocator locator) {
        this.rooms = rooms;
        this.roomTypes = roomTypes;
        this.audits = audits;
        this.locator = locator;
    }

    /**
     * Rooms of the hotel by room number. Every filter is optional: room type, floor (case-insensitive; or
     * {@code noFloor} for rooms without one), status, and active.
     */
    public List<RoomView> list(
            UUID actorId, UUID organizationId, UUID hotelId,
            UUID roomTypeId, String floor, boolean noFloor, RoomStatus status, Boolean active) {
        locator.forRead(actorId, organizationId, hotelId);
        String floorFilter = HotelText.stripToNull(floor);
        return rooms.findAll(
                        RoomSpecifications.matching(hotelId, roomTypeId, floorFilter, noFloor, status, active),
                        Sort.by("roomNumber"))
                .stream().map(RoomView::from).toList();
    }

    /** Active rooms counted by status and grouped by floor (case-insensitively), floors in alphabetical order. */
    public RoomSummaryView summary(UUID actorId, UUID organizationId, UUID hotelId) {
        locator.forRead(actorId, organizationId, hotelId);
        Map<RoomStatus, Long> byStatus = new EnumMap<>(RoomStatus.class);
        for (RoomStatus value : RoomStatus.values()) {
            byStatus.put(value, 0L);
        }
        long total = 0;
        for (RoomRepository.StatusCount count : rooms.countActiveByStatus(hotelId)) {
            byStatus.put(count.getStatus(), count.getTotal());
            total += count.getTotal();
        }
        List<RoomSummaryView.FloorGroup> floors = rooms.countActiveByFloor(hotelId).stream()
                .sorted((a, b) -> {
                    if (a.getFloorKey() == null) return b.getFloorKey() == null ? 0 : 1;   // no floor last
                    if (b.getFloorKey() == null) return -1;
                    return a.getFloorKey().compareTo(b.getFloorKey());
                })
                .map(group -> new RoomSummaryView.FloorGroup(group.getLabel(), group.getTotal()))
                .toList();
        return new RoomSummaryView(total, byStatus, floors);
    }

    public RoomView get(UUID actorId, UUID organizationId, UUID hotelId, UUID roomId) {
        locator.forRead(actorId, organizationId, hotelId);
        return RoomView.from(find(hotelId, roomId));
    }

    @Transactional
    public RoomView create(UUID actorId, UUID organizationId, UUID hotelId, RoomRequest request) {
        Hotel hotel = locator.lockForWrite(actorId, organizationId, hotelId, true);
        Fields fields = Fields.of(request.roomNumber(), request.floor(), request.notes());
        RoomType type = requireUsableType(hotelId, request.roomTypeId());
        if (rooms.existsByHotelAndRoomNumber(hotelId, fields.roomNumber())) {
            throw HotelConflictException.roomNumberExists();
        }
        Room room = new Room(hotel, type, fields.roomNumber(), fields.floor(), fields.notes());
        rooms.save(room);
        audit(actorId, organizationId, hotelId, AuditAction.ROOM_CREATED, room, Map.of());
        return RoomView.from(room);
    }

    @Transactional
    public RoomView update(UUID actorId, UUID organizationId, UUID hotelId, UUID roomId, RoomUpdateRequest request) {
        locator.lockForWrite(actorId, organizationId, hotelId, true);
        Room room = find(hotelId, roomId);
        // The hotel row is locked, so the room cannot change between this comparison and the write below.
        if (request.version() == null || !request.version().equals(room.getVersion())) {
            throw HotelConflictException.roomVersionConflict();
        }
        if (!room.isActive()) {
            throw HotelConflictException.roomInactive();
        }
        Fields fields = Fields.of(request.roomNumber(), request.floor(), request.notes());

        RoomType type = room.getRoomType();
        if (!type.getId().equals(request.roomTypeId())) {
            if (room.getStatus() == RoomStatus.OCCUPIED) {
                throw HotelConflictException.roomOccupied();
            }
            type = requireUsableType(hotelId, request.roomTypeId());
        }
        if (rooms.existsByHotelAndRoomNumberExcluding(hotelId, fields.roomNumber(), roomId)) {
            throw HotelConflictException.roomNumberExists();
        }
        room.edit(type, fields.roomNumber(), fields.floor(), fields.notes());
        rooms.saveAndFlush(room);   // flush now so the version in the response is the new one
        audit(actorId, organizationId, hotelId, AuditAction.ROOM_UPDATED, room, Map.of());
        return RoomView.from(room);
    }

    /** Retires or restores a room. An occupied room cannot be retired. The current state changes nothing. */
    @Transactional
    public RoomView changeActive(UUID actorId, UUID organizationId, UUID hotelId, UUID roomId, boolean active) {
        locator.lockForWrite(actorId, organizationId, hotelId, true);
        Room room = find(hotelId, roomId);
        if (room.isActive() != active) {
            if (!active && room.getStatus() == RoomStatus.OCCUPIED) {
                throw HotelConflictException.roomOccupied();
            }
            room.changeActive(active);
            rooms.saveAndFlush(room);
            audit(actorId, organizationId, hotelId,
                    active ? AuditAction.ROOM_ACTIVATED : AuditAction.ROOM_DEACTIVATED, room, Map.of());
        }
        return RoomView.from(room);
    }

    /**
     * A manual status change (housekeeping or maintenance). Refused with 409 when the room is retired, or when the
     * move is not allowed from the current status (this includes OCCUPIED, which only check-in sets). The audit
     * event records the old and the new status.
     */
    @Transactional
    public RoomView changeStatus(
            UUID actorId, UUID organizationId, UUID hotelId, UUID roomId, RoomStatus target) {
        locator.lockForWrite(actorId, organizationId, hotelId, true);
        Room room = find(hotelId, roomId);
        if (!room.isActive()) {
            throw HotelConflictException.roomInactive();
        }
        RoomStatus from = room.getStatus();
        room.changeStatusManually(target);
        rooms.saveAndFlush(room);
        Map<String, Object> details = new HashMap<>();
        details.put("fromStatus", from.name());
        details.put("toStatus", target.name());
        audit(actorId, organizationId, hotelId, AuditAction.ROOM_STATUS_CHANGED, room, details);
        return RoomView.from(room);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private Room find(UUID hotelId, UUID roomId) {
        return rooms.findByIdAndHotelId(roomId, hotelId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Room not found"));
    }

    /** The room type must exist in this hotel (404 otherwise) and be active (409 otherwise). */
    private RoomType requireUsableType(UUID hotelId, UUID roomTypeId) {
        RoomType type = roomTypes.findByIdAndHotelId(roomTypeId, hotelId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Room type not found"));
        if (!type.isActive()) {
            throw HotelConflictException.roomTypeInactive();
        }
        return type;
    }

    private void audit(
            UUID actorId, UUID organizationId, UUID hotelId, AuditAction action, Room room, Map<String, Object> extra) {
        Map<String, Object> details = new HashMap<>(extra);
        details.put("hotelId", hotelId.toString());
        audits.save(AuditEvent.of(Instant.now(), actorId, action, organizationId, AuditSubjectType.ROOM,
                room.getId(), details));
    }

    /** Room number, floor and notes after trimming. A blank room number is a 400; a blank floor or note is "not set". */
    record Fields(String roomNumber, String floor, String notes) {

        static Fields of(String rawRoomNumber, String rawFloor, String rawNotes) {
            String roomNumber = HotelText.strip(rawRoomNumber);
            if (roomNumber == null || roomNumber.isEmpty()) {
                throw bad("roomNumber: must not be blank");
            }
            if (roomNumber.length() > ROOM_NUMBER_MAX) {
                throw bad("roomNumber: size must be at most " + ROOM_NUMBER_MAX);
            }
            String floor = HotelText.stripToNull(rawFloor);
            if (floor != null && floor.length() > FLOOR_MAX) {
                throw bad("floor: size must be at most " + FLOOR_MAX);
            }
            String notes = HotelText.stripToNull(rawNotes);
            if (notes != null && notes.length() > NOTES_MAX) {
                throw bad("notes: size must be at most " + NOTES_MAX);
            }
            return new Fields(roomNumber, floor, notes);
        }

        private static ResponseStatusException bad(String message) {
            return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }
}
