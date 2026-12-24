package com.hotelmanagement.hotel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditSubjectType;
import com.hotelmanagement.organization.MembershipStatus;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationRole;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

class RoomServiceTest extends HotelServiceTestBase {

    private RoomService service;
    private RoomType type;

    @BeforeEach
    void setUp() {
        service = new RoomService(rooms, roomTypes, audits, locator);
        type = new RoomType(hotel, "Standard");
        type.define("Standard", null, null, 2, List.of(), Map.of("DOUBLE", 1));
        when(roomTypes.findByIdAndHotelId(type.getId(), hotel.getId())).thenReturn(Optional.of(type));
        when(rooms.save(any(Room.class))).thenAnswer(call -> call.getArgument(0));
    }

    private RoomRequest request(String number, String floor) {
        return new RoomRequest(type.getId(), number, floor, null);
    }

    /** An edit of the room as the client last read it: same type, the room's current version. */
    private RoomUpdateRequest edit(Room room, String number, String floor) {
        return new RoomUpdateRequest(room.getVersion(), type.getId(), number, floor, null);
    }

    /** A room as the database would hold it: saved once, so it has a version. */
    private Room existing(String number, String floor) {
        Room room = new Room(hotel, type, number, floor, null);
        ReflectionTestUtils.setField(room, "version", 4L);
        when(rooms.findByIdAndHotelId(room.getId(), hotel.getId())).thenReturn(Optional.of(room));
        return room;
    }

    // ----- create ----------------------------------------------------------------------------------------------

    @Test
    void createTrimsTheNumberAndFloorAndStartsAvailable() {
        RoomView view = service.create(owner, organization.getId(), hotel.getId(), request("  G1\t", " Ground Floor "));

        assertEquals("G1", view.roomNumber());
        assertEquals("Ground Floor", view.floor());
        assertEquals(RoomStatus.AVAILABLE, view.status());
        assertTrue(view.active());
        assertEquals(type.getId(), view.roomTypeId());
        assertEquals(List.of(RoomStatus.DIRTY, RoomStatus.MAINTENANCE), view.allowedStatusChanges());
    }

    @Test
    void numbersAreFreeTextAndNeverGenerated() {
        for (String number : List.of("101", "G1", "B2", "A101", "Suite 7")) {
            assertEquals(number, service.create(owner, organization.getId(), hotel.getId(), request(number, null)).roomNumber());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t", "\n", "\r\n", "\f", "\u00a0", "\u3000", " \t\n\u00a0 "})
    void blankRoomNumbersOfAnyKindOfWhitespaceAreRejected(String blank) {
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> service.create(owner, organization.getId(), hotel.getId(), request(blank, null)));
        verify(rooms, never()).save(any());
    }

    @Test
    void aBlankFloorMeansNoFloorAndATooLongNumberOrFloorIsRejected() {
        assertNull(service.create(owner, organization.getId(), hotel.getId(), request("1", " \t ")).floor());
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(owner, organization.getId(), hotel.getId(),
                request("N".repeat(21), null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(owner, organization.getId(), hotel.getId(),
                request("2", "F".repeat(51))));
    }

    @Test
    void aDuplicateNumberIsRefusedWhateverTheFloor() {
        when(rooms.existsByHotelAndRoomNumber(hotel.getId(), "101")).thenReturn(true);

        assertConflict(HotelConflictException.ROOM_NUMBER_ALREADY_EXISTS,
                () -> service.create(owner, organization.getId(), hotel.getId(), request(" 101 ", "Second Floor")));
        verify(rooms, never()).save(any());
    }

    @Test
    void theRoomTypeMustBelongToThisHotelAndBeActive() {
        RoomRequest foreign = new RoomRequest(UUID.randomUUID(), "5", null, null);
        assertStatus(HttpStatus.NOT_FOUND, () -> service.create(owner, organization.getId(), hotel.getId(), foreign));

        type.changeStatus(false);
        assertConflict(HotelConflictException.ROOM_TYPE_INACTIVE,
                () -> service.create(owner, organization.getId(), hotel.getId(), request("5", null)));
        verify(rooms, never()).save(any());
    }

    @Test
    void createLocksTheHotelFirstAndWritesOneAuditEvent() {
        RoomView view = service.create(owner, organization.getId(), hotel.getId(), request("101", "1"));

        InOrder order = inOrder(hotels, rooms);
        order.verify(hotels).findByIdAndOrganizationIdForUpdate(hotel.getId(), organization.getId());
        order.verify(rooms).existsByHotelAndRoomNumber(hotel.getId(), "101");
        AuditEvent event = savedAudits().getFirst();
        assertEquals(AuditAction.ROOM_CREATED, event.getAction());
        assertEquals(AuditSubjectType.ROOM, event.getSubjectType());
        assertEquals(view.id(), event.getSubjectId());
        assertEquals(owner, event.getActorUserId());
    }

    @Test
    void anInactiveHotelRefusesEveryRoomWrite() {
        Room room = existing("101", null);
        hotel.changeStatus(false);
        UUID orgId = organization.getId();
        UUID hotelId = hotel.getId();

        assertConflict(HotelConflictException.HOTEL_INACTIVE, () -> service.create(owner, orgId, hotelId, request("9", null)));
        assertConflict(HotelConflictException.HOTEL_INACTIVE, () -> service.update(owner, orgId, hotelId, room.getId(), edit(room, "9", null)));
        assertConflict(HotelConflictException.HOTEL_INACTIVE, () -> service.changeActive(owner, orgId, hotelId, room.getId(), false));
        assertConflict(HotelConflictException.HOTEL_INACTIVE, () -> service.changeStatus(owner, orgId, hotelId, room.getId(), RoomStatus.DIRTY));
        assertEquals(RoomStatus.AVAILABLE, room.getStatus());
    }

    // ----- update ----------------------------------------------------------------------------------------------

    @Test
    void updateChangesTheNumberFloorAndNotes() {
        Room room = existing("101", null);

        RoomView view = service.update(owner, organization.getId(), hotel.getId(), room.getId(),
                new RoomUpdateRequest(room.getVersion(), type.getId(), " 102 ", " First Floor ", " corner "));

        assertEquals("102", view.roomNumber());
        assertEquals("First Floor", view.floor());
        assertEquals("corner", view.notes());
        assertEquals(AuditAction.ROOM_UPDATED, savedAudits().getFirst().getAction());
    }

    @Test
    void updateKeepingTheOwnNumberIsNotADuplicate() {
        Room room = existing("101", null);
        when(rooms.existsByHotelAndRoomNumberExcluding(hotel.getId(), "101", room.getId())).thenReturn(false);
        when(rooms.existsByHotelAndRoomNumber(hotel.getId(), "101")).thenReturn(true);   // would be true without the exclusion

        assertEquals("101", service.update(owner, organization.getId(), hotel.getId(), room.getId(), edit(room, "101", "2")).roomNumber());
    }

    @Test
    void updateToAnotherRoomsNumberIsRefused() {
        Room room = existing("101", null);
        when(rooms.existsByHotelAndRoomNumberExcluding(hotel.getId(), "102", room.getId())).thenReturn(true);

        assertConflict(HotelConflictException.ROOM_NUMBER_ALREADY_EXISTS,
                () -> service.update(owner, organization.getId(), hotel.getId(), room.getId(), edit(room, "102", null)));
        assertEquals("101", room.getRoomNumber());
    }

    @Test
    void aRetiredRoomCannotBeEdited() {
        Room room = existing("101", null);
        room.changeActive(false);
        assertConflict(HotelConflictException.ROOM_INACTIVE,
                () -> service.update(owner, organization.getId(), hotel.getId(), room.getId(), edit(room, "101", "2")));
    }

    @Test
    void anOccupiedRoomCannotChangeTypeButCanChangeItsFloor() {
        Room room = existing("101", null);
        room.changeStatusByWorkflow(RoomStatus.OCCUPIED);
        RoomType other = new RoomType(hotel, "Suite");
        when(roomTypes.findByIdAndHotelId(other.getId(), hotel.getId())).thenReturn(Optional.of(other));

        assertConflict(HotelConflictException.ROOM_OCCUPIED, () -> service.update(owner, organization.getId(),
                hotel.getId(), room.getId(), new RoomUpdateRequest(room.getVersion(), other.getId(), "101", null, null)));
        assertEquals("3", service.update(owner, organization.getId(), hotel.getId(), room.getId(), edit(room, "101", "3")).floor());
    }

    @Test
    void changingToAnInactiveTypeIsRefused() {
        Room room = existing("101", null);
        RoomType off = new RoomType(hotel, "Old");
        off.changeStatus(false);
        when(roomTypes.findByIdAndHotelId(off.getId(), hotel.getId())).thenReturn(Optional.of(off));

        assertConflict(HotelConflictException.ROOM_TYPE_INACTIVE, () -> service.update(owner, organization.getId(),
                hotel.getId(), room.getId(), new RoomUpdateRequest(room.getVersion(), off.getId(), "101", null, null)));
    }

    // ----- stale updates (optimistic concurrency) ---------------------------------------------------------------

    @Test
    void updateWithTheCurrentVersionIsAppliedAndFlushedSoTheNewVersionIsReturned() {
        Room room = existing("101", null);

        service.update(owner, organization.getId(), hotel.getId(), room.getId(), edit(room, "102", "2"));

        assertEquals("102", room.getRoomNumber());
        verify(rooms).saveAndFlush(room);
        assertEquals(1, savedAudits().size());
    }

    @Test
    void updateWithAStaleVersionIsRefusedAndChangesNothing() {
        Room room = existing("101", "1");
        RoomUpdateRequest stale = new RoomUpdateRequest(3L, type.getId(), "102", "2", "changed");

        assertConflict(HotelConflictException.ROOM_VERSION_CONFLICT,
                () -> service.update(owner, organization.getId(), hotel.getId(), room.getId(), stale));

        assertEquals("101", room.getRoomNumber());
        assertEquals("1", room.getFloor());
        assertNull(room.getNotes());
        verify(rooms, never()).saveAndFlush(any(Room.class));
        assertEquals(0, savedAudits().size());
    }

    @Test
    void aVersionFromTheFutureIsRefusedToo() {
        Room room = existing("101", null);
        assertConflict(HotelConflictException.ROOM_VERSION_CONFLICT, () -> service.update(owner, organization.getId(),
                hotel.getId(), room.getId(), new RoomUpdateRequest(5L, type.getId(), "102", null, null)));
    }

    @Test
    void aMissingVersionIsNeverAcceptedAsAFallback() {
        Room room = existing("101", null);
        assertConflict(HotelConflictException.ROOM_VERSION_CONFLICT, () -> service.update(owner, organization.getId(),
                hotel.getId(), room.getId(), new RoomUpdateRequest(null, type.getId(), "102", null, null)));
        assertEquals("101", room.getRoomNumber());
    }

    @Test
    void theVersionIsCheckedAfterTheHotelLockAndBeforeAnyOtherRule() {
        Room room = existing("101", null);
        RoomUpdateRequest stale = new RoomUpdateRequest(0L, type.getId(), "102", null, null);

        assertConflict(HotelConflictException.ROOM_VERSION_CONFLICT,
                () -> service.update(owner, organization.getId(), hotel.getId(), room.getId(), stale));

        InOrder order = inOrder(lockTimeout, hotels, rooms);
        order.verify(lockTimeout).applyToCurrentTransaction();
        order.verify(hotels).findByIdAndOrganizationIdForUpdate(hotel.getId(), organization.getId());
        order.verify(rooms).findByIdAndHotelId(room.getId(), hotel.getId());
        verify(rooms, never()).existsByHotelAndRoomNumberExcluding(any(), any(), any());
    }

    @Test
    void aStaleEditOfARetiredRoomReportsTheConflictFirstSoTheClientReloads() {
        Room room = existing("101", null);
        room.changeActive(false);
        assertConflict(HotelConflictException.ROOM_VERSION_CONFLICT, () -> service.update(owner, organization.getId(),
                hotel.getId(), room.getId(), new RoomUpdateRequest(0L, type.getId(), "101", null, null)));
    }

    @Test
    void statusAndActiveChangesAreFlushedToo() {
        Room room = existing("101", null);
        service.changeStatus(owner, organization.getId(), hotel.getId(), room.getId(), RoomStatus.DIRTY);
        service.changeActive(owner, organization.getId(), hotel.getId(), room.getId(), false);
        verify(rooms, times(2)).saveAndFlush(room);
    }

    // ----- room type active flag -----------------------------------------------------------------------------------

    @Test
    void theViewSaysWhetherTheRoomsTypeIsActive() {
        Room room = existing("101", null);
        assertTrue(service.get(owner, organization.getId(), hotel.getId(), room.getId()).roomTypeActive());

        type.changeStatus(false);
        assertFalse(service.get(owner, organization.getId(), hotel.getId(), room.getId()).roomTypeActive());
    }

    @Test
    void aRoomMayKeepAnInactiveTypeWhenItIsEditedWithoutChangingTheType() {
        Room room = existing("101", null);
        type.changeStatus(false);

        RoomView view = service.update(owner, organization.getId(), hotel.getId(), room.getId(), edit(room, "101", "7"));

        assertEquals("7", view.floor());
        assertEquals(type.getId(), view.roomTypeId());
        assertFalse(view.roomTypeActive());
    }

    @Test
    void anInactiveTypeStillCannotBeChosenForANewRoomOrAChange() {
        Room room = existing("101", null);
        type.changeStatus(false);

        assertConflict(HotelConflictException.ROOM_TYPE_INACTIVE,
                () -> service.create(owner, organization.getId(), hotel.getId(), request("102", null)));
        RoomType active = new RoomType(hotel, "Suite");
        when(roomTypes.findByIdAndHotelId(active.getId(), hotel.getId())).thenReturn(Optional.of(active));
        RoomView moved = service.update(owner, organization.getId(), hotel.getId(), room.getId(),
                new RoomUpdateRequest(room.getVersion(), active.getId(), "101", null, null));
        assertTrue(moved.roomTypeActive());
        assertEquals("Suite", moved.roomTypeName());
    }

    // ----- activate and deactivate -------------------------------------------------------------------------------

    @Test
    void retiringAndRestoringARoomIsAuditedAndKeepsTheRoom() {
        Room room = existing("101", null);

        assertFalse(service.changeActive(owner, organization.getId(), hotel.getId(), room.getId(), false).active());
        assertTrue(service.changeActive(owner, organization.getId(), hotel.getId(), room.getId(), true).active());
        service.changeActive(owner, organization.getId(), hotel.getId(), room.getId(), true);

        List<AuditEvent> events = savedAudits();
        assertEquals(2, events.size());
        assertEquals(AuditAction.ROOM_DEACTIVATED, events.get(0).getAction());
        assertEquals(AuditAction.ROOM_ACTIVATED, events.get(1).getAction());
        verify(rooms, never()).delete(any(Room.class));
        verify(rooms, never()).deleteById(any());
    }

    @Test
    void anOccupiedRoomCannotBeRetired() {
        Room room = existing("101", null);
        room.changeStatusByWorkflow(RoomStatus.OCCUPIED);

        assertConflict(HotelConflictException.ROOM_OCCUPIED,
                () -> service.changeActive(owner, organization.getId(), hotel.getId(), room.getId(), false));
        assertTrue(room.isActive());
        assertTrue(savedAudits().isEmpty());
    }

    // ----- status changes ----------------------------------------------------------------------------------------

    @Test
    void allowedStatusChangesAreAppliedAndAuditedWithOldAndNewStatus() {
        Room room = existing("101", null);

        assertEquals(RoomStatus.DIRTY,
                service.changeStatus(owner, organization.getId(), hotel.getId(), room.getId(), RoomStatus.DIRTY).status());
        assertEquals(RoomStatus.MAINTENANCE,
                service.changeStatus(owner, organization.getId(), hotel.getId(), room.getId(), RoomStatus.MAINTENANCE).status());
        assertEquals(RoomStatus.AVAILABLE,
                service.changeStatus(owner, organization.getId(), hotel.getId(), room.getId(), RoomStatus.AVAILABLE).status());

        List<AuditEvent> events = savedAudits();
        assertEquals(3, events.size());
        assertEquals(AuditAction.ROOM_STATUS_CHANGED, events.getFirst().getAction());
        assertEquals("AVAILABLE", events.getFirst().getDetails().get("fromStatus"));
        assertEquals("DIRTY", events.getFirst().getDetails().get("toStatus"));
    }

    @Test
    void occupiedCannotBeSetThroughTheApiAndLeavesTheRoomUnchanged() {
        Room room = existing("101", null);

        assertThrowsTransition(() -> service.changeStatus(owner, organization.getId(), hotel.getId(), room.getId(), RoomStatus.OCCUPIED));
        assertEquals(RoomStatus.AVAILABLE, room.getStatus());
        assertTrue(savedAudits().isEmpty());
    }

    @Test
    void anOccupiedRoomCannotBeMovedByHand() {
        Room room = existing("101", null);
        room.changeStatusByWorkflow(RoomStatus.OCCUPIED);

        for (RoomStatus target : RoomStatus.values()) {
            assertThrowsTransition(() -> service.changeStatus(owner, organization.getId(), hotel.getId(), room.getId(), target));
        }
        assertEquals(RoomStatus.OCCUPIED, room.getStatus());
    }

    @Test
    void movingToTheSameStatusIsRefused() {
        Room room = existing("101", null);
        assertThrowsTransition(() -> service.changeStatus(owner, organization.getId(), hotel.getId(), room.getId(), RoomStatus.AVAILABLE));
    }

    @Test
    void aRetiredRoomCannotChangeStatus() {
        Room room = existing("101", null);
        room.changeActive(false);
        assertConflict(HotelConflictException.ROOM_INACTIVE,
                () -> service.changeStatus(owner, organization.getId(), hotel.getId(), room.getId(), RoomStatus.DIRTY));
    }

    @Test
    void statusChangeLocksTheHotelRowFirst() {
        Room room = existing("101", null);
        service.changeStatus(owner, organization.getId(), hotel.getId(), room.getId(), RoomStatus.DIRTY);

        InOrder order = inOrder(hotels, rooms);
        order.verify(hotels).findByIdAndOrganizationIdForUpdate(hotel.getId(), organization.getId());
        order.verify(rooms).findByIdAndHotelId(room.getId(), hotel.getId());
    }

    private static void assertThrowsTransition(org.junit.jupiter.api.function.Executable action) {
        org.junit.jupiter.api.Assertions.assertThrows(InvalidRoomStatusTransitionException.class, action);
    }

    // ----- reading ---------------------------------------------------------------------------------------------------

    @Test
    void listPassesTheHotelAndFiltersAndStripsTheFloor() {
        Room room = existing("101", "First Floor");
        when(rooms.findAll(any(org.springframework.data.jpa.domain.Specification.class), any(org.springframework.data.domain.Sort.class)))
                .thenReturn(List.of(room));

        List<RoomView> views = service.list(owner, organization.getId(), hotel.getId(),
                type.getId(), "  first floor ", false, RoomStatus.AVAILABLE, true);

        assertEquals(1, views.size());
        assertEquals("101", views.getFirst().roomNumber());
        verify(hotels).findByIdAndOrganizationId(hotel.getId(), organization.getId());
    }

    @Test
    void getAnotherHotelsRoomIs404() {
        assertStatus(HttpStatus.NOT_FOUND, () -> service.get(owner, organization.getId(), hotel.getId(), UUID.randomUUID()));
    }

    @Test
    void summaryCountsByStatusAndGroupsFloorsWithNoFloorLast() {
        RoomRepository.StatusCount available = mock(RoomRepository.StatusCount.class);
        when(available.getStatus()).thenReturn(RoomStatus.AVAILABLE);
        when(available.getTotal()).thenReturn(5L);
        RoomRepository.StatusCount dirty = mock(RoomRepository.StatusCount.class);
        when(dirty.getStatus()).thenReturn(RoomStatus.DIRTY);
        when(dirty.getTotal()).thenReturn(2L);
        when(rooms.countActiveByStatus(hotel.getId())).thenReturn(List.of(available, dirty));
        RoomRepository.FloorCount noFloor = floor(null, null, 1);
        RoomRepository.FloorCount second = floor("second floor", "Second Floor", 3);
        RoomRepository.FloorCount ground = floor("ground floor", "Ground Floor", 3);
        when(rooms.countActiveByFloor(hotel.getId())).thenReturn(List.of(noFloor, second, ground));

        RoomSummaryView summary = service.summary(owner, organization.getId(), hotel.getId());

        assertEquals(7, summary.totalRooms());
        assertEquals(5L, summary.byStatus().get(RoomStatus.AVAILABLE));
        assertEquals(0L, summary.byStatus().get(RoomStatus.OCCUPIED));
        // Arrays.asList, not List.of: the no-floor group has a null floor, which List.of rejects.
        assertEquals(Arrays.asList("Ground Floor", "Second Floor", null),
                summary.floors().stream().map(RoomSummaryView.FloorGroup::floor).toList());
    }

    private static RoomRepository.FloorCount floor(String key, String label, long total) {
        RoomRepository.FloorCount count = mock(RoomRepository.FloorCount.class);
        when(count.getFloorKey()).thenReturn(key);
        when(count.getLabel()).thenReturn(label);
        when(count.getTotal()).thenReturn(total);
        return count;
    }

    // ----- authorization -----------------------------------------------------------------------------------------------

    @Test
    void aPlainMemberAndOutsidersAreRefusedBeforeAnyDataIsTouched() {
        UUID member = actorWith(organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        UUID outsider = actorWith(new Organization("Theirs"), OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        UUID orgId = organization.getId();
        UUID hotelId = hotel.getId();
        UUID roomId = UUID.randomUUID();

        assertStatus(HttpStatus.FORBIDDEN, () -> service.list(member, orgId, hotelId, null, null, false, null, null));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.summary(member, orgId, hotelId));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.get(member, orgId, hotelId, roomId));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.create(member, orgId, hotelId, request("1", null)));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.update(member, orgId, hotelId, roomId, new RoomUpdateRequest(1L, type.getId(), "1", null, null)));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.changeActive(member, orgId, hotelId, roomId, false));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.changeStatus(member, orgId, hotelId, roomId, RoomStatus.DIRTY));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.create(outsider, orgId, hotelId, request("1", null)));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.changeStatus(outsider, orgId, hotelId, roomId, RoomStatus.DIRTY));
        verifyNoInteractions(hotels, rooms, audits, lockTimeout);
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"INACTIVE", "INVITED", "SUSPENDED"})
    void nonActiveMembershipsGet404(MembershipStatus status) {
        UUID actor = actorWith(organization, OrganizationRole.ORGANIZATION_OWNER, status);
        assertStatus(HttpStatus.NOT_FOUND, () -> service.create(actor, organization.getId(), hotel.getId(), request("1", null)));
        verifyNoInteractions(rooms, audits);
    }

    @Test
    void aRoomUnderAnotherHotelOfTheSameOrganizationIs404() {
        Hotel sibling = new Hotel(organization, "HTL-002", "Annex");
        stubHotel(sibling);
        Room room = existing("101", null);   // belongs to `hotel`, looked up only by (roomId, hotelId)

        assertStatus(HttpStatus.NOT_FOUND, () -> service.get(owner, organization.getId(), sibling.getId(), room.getId()));
        assertStatus(HttpStatus.NOT_FOUND,
                () -> service.changeStatus(owner, organization.getId(), sibling.getId(), room.getId(), RoomStatus.DIRTY));
        assertEquals(RoomStatus.AVAILABLE, room.getStatus());
    }
}
