package com.hotelmanagement.hotel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditSubjectType;
import com.hotelmanagement.organization.MembershipStatus;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationRole;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;

/** HotelService over mocked repositories: code generation, details, deactivation rule, roles, tenants, audit. */
class HotelServiceTest extends HotelServiceTestBase {

    private final HotelService service() {
        return new HotelService(organizations, hotels, rooms, roomTypes, audits, access, locator);
    }

    private HotelService service;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        service = service();
        when(organizations.findByIdForUpdate(organization.getId())).thenReturn(Optional.of(organization));
        when(hotels.save(any(Hotel.class))).thenAnswer(call -> call.getArgument(0));
    }

    private static CreateHotelRequest nameOnly(String name) {
        return new CreateHotelRequest(name, null, null, null, null, null, null, null, null);
    }

    private static UpdateHotelRequest renameOnly(String name) {
        return new UpdateHotelRequest(name, null, null, null, null, null, null, null, null);
    }

    // ----- creating a hotel: code generation -----------------------------------------------------------------

    @Test
    void createGeneratesTheNextCodeAndStripsTheName() {
        HotelView first = service.create(owner, organization.getId(), nameOnly("  Central \t"));
        HotelView second = service.create(owner, organization.getId(), nameOnly("Annex"));
        HotelView third = service.create(owner, organization.getId(), nameOnly("Harbor"));

        assertEquals("HTL-001", first.code());
        assertEquals("HTL-002", second.code());
        assertEquals("HTL-003", third.code());
        assertEquals("Central", first.name());
        assertEquals("ACTIVE", first.status());
        assertTrue(first.active());
        assertEquals(organization.getId(), first.organizationId());
        assertEquals(3, organization.getHotelCodeSeq());
    }

    @Test
    void codesGrowPastThreeDigits() {
        assertEquals("HTL-999", Hotel.codeFor(999));
        assertEquals("HTL-1000", Hotel.codeFor(1000));
    }

    @Test
    void createLocksTheOrganizationRowBeforeSavingTheHotel() {
        service.create(owner, organization.getId(), nameOnly("Central"));

        InOrder order = inOrder(organizations, hotels);
        order.verify(organizations).findByIdForUpdate(organization.getId());
        order.verify(hotels).save(any(Hotel.class));
        verify(organizations, never()).findById(any());
    }

    @Test
    void createIgnoresAnyCodeTheClientTriesToSend() {
        // A JSON body with "code" deserializes into the same record: the field simply does not exist.
        HotelView created = service.create(owner, organization.getId(), nameOnly("Central"));
        assertEquals("HTL-001", created.code());
    }

    @Test
    void createStoresCleanedDetailsAndNullForBlankOnes() {
        HotelView created = service.create(owner, organization.getId(), new CreateHotelRequest(
                "Central", "  Quiet hotel ", " 1 Main St ", "Pune", "   ", "India", " 411001 ", "\t", "desk@central.example"));

        assertEquals("Quiet hotel", created.description());
        assertEquals("1 Main St", created.addressLine());
        assertEquals("Pune", created.city());
        assertNull(created.state());
        assertEquals("India", created.country());
        assertEquals("411001", created.postalCode());
        assertNull(created.contactNumber());
        assertEquals("desk@central.example", created.email());
    }

    @Test
    void createRejectsABlankNameOfAnyKindOfWhitespace() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(owner, organization.getId(), nameOnly(" \u00a0\t\n")));
        verify(hotels, never()).save(any());
        assertEquals(0, organization.getHotelCodeSeq());
    }

    @Test
    void createWritesOneAuditEventWithTheCodeAndTheActor() {
        HotelView created = service.create(owner, organization.getId(), nameOnly("Central"));

        List<AuditEvent> events = savedAudits();
        assertEquals(1, events.size());
        AuditEvent event = events.getFirst();
        assertEquals(AuditAction.HOTEL_CREATED, event.getAction());
        assertEquals(AuditSubjectType.HOTEL, event.getSubjectType());
        assertEquals(created.id(), event.getSubjectId());
        assertEquals(owner, event.getActorUserId());
        assertEquals(organization.getId(), event.getOrganizationId());
        assertEquals("HTL-001", event.getDetails().get("code"));
    }

    // ----- updating --------------------------------------------------------------------------------------------

    @Test
    void renameOnlyBodyKeepsEveryDetailAndTheCode() {
        hotel.changeDetails("Desc", "Addr", "City", "State", "Country", "123", "555", "a@b.example");

        HotelView result = service.update(owner, organization.getId(), hotel.getId(), renameOnly("  Harbor  "));

        assertEquals("Harbor", result.name());
        assertEquals("HTL-001", result.code());
        assertEquals("Desc", result.description());
        assertEquals("Addr", result.addressLine());
        assertEquals("City", result.city());
        assertEquals("a@b.example", result.email());
    }

    @Test
    void updateReplacesGivenDetailsAndBlankClearsOne() {
        hotel.changeDetails("Desc", "Addr", "City", "State", "Country", "123", "555", "a@b.example");

        HotelView result = service.update(owner, organization.getId(), hotel.getId(), new UpdateHotelRequest(
                "Central", "New desc", null, "  ", null, null, null, null, null));

        assertEquals("New desc", result.description());
        assertEquals("Addr", result.addressLine());
        assertNull(result.city());
        assertEquals("State", result.state());
    }

    @Test
    void updateTakesTheHotelRowLockAndRecordsOnlyFieldNames() {
        service.update(owner, organization.getId(), hotel.getId(), new UpdateHotelRequest(
                "Harbor", null, null, "Goa", null, null, null, null, "front@harbor.example"));

        verify(hotels).findByIdAndOrganizationIdForUpdate(hotel.getId(), organization.getId());
        AuditEvent event = savedAudits().getFirst();
        assertEquals(AuditAction.HOTEL_UPDATED, event.getAction());
        assertEquals("name,city,email", event.getDetails().get("fields"));
        assertFalse(event.getDetails().toString().contains("harbor.example"));
        assertFalse(event.getDetails().toString().contains("Goa"));
    }

    @Test
    void updateWithNothingChangedWritesNoAuditEvent() {
        service.update(owner, organization.getId(), hotel.getId(), renameOnly("Central"));
        assertTrue(savedAudits().isEmpty());
    }

    @Test
    void anInactiveHotelCanStillBeEdited() {
        hotel.changeStatus(false);
        assertEquals("Harbor", service.update(owner, organization.getId(), hotel.getId(), renameOnly("Harbor")).name());
    }

    // ----- reading ---------------------------------------------------------------------------------------------

    @Test
    void getReturnsTheHotelWithRoomStatistics() {
        RoomRepository.HotelRoomCount available = count(hotel.getId(), RoomStatus.AVAILABLE, true, 3);
        RoomRepository.HotelRoomCount dirty = count(hotel.getId(), RoomStatus.DIRTY, true, 1);
        RoomRepository.HotelRoomCount retired = count(hotel.getId(), RoomStatus.AVAILABLE, false, 2);
        when(rooms.countByHotel(hotel.getId())).thenReturn(List.of(available, dirty, retired));
        when(roomTypes.countByHotelIdAndActiveTrue(hotel.getId())).thenReturn(4L);

        HotelRoomStats stats = service.get(owner, organization.getId(), hotel.getId()).roomStats();

        assertEquals(4, stats.activeRooms());
        assertEquals(2, stats.retiredRooms());
        assertEquals(3, stats.byStatus().get(RoomStatus.AVAILABLE));
        assertEquals(1, stats.byStatus().get(RoomStatus.DIRTY));
        assertEquals(0, stats.byStatus().get(RoomStatus.OCCUPIED));
        assertEquals(0, stats.byStatus().get(RoomStatus.MAINTENANCE));
        assertEquals(4, stats.roomTypes());
    }

    @Test
    void listCountsEachHotelFromTheGroupedQueries() {
        Hotel other = new Hotel(organization, "HTL-002", "Annex");
        when(hotels.findByOrganizationIdOrderByName(organization.getId())).thenReturn(List.of(other, hotel));
        RoomRepository.HotelRoomCount occupied = count(hotel.getId(), RoomStatus.OCCUPIED, true, 2);
        when(rooms.countByOrganization(organization.getId())).thenReturn(List.of(occupied));
        RoomTypeRepository.HotelTypeCount types = mock(RoomTypeRepository.HotelTypeCount.class);
        when(types.getHotelId()).thenReturn(hotel.getId());
        when(types.getTotal()).thenReturn(5L);
        when(roomTypes.countActiveByOrganization(organization.getId())).thenReturn(List.of(types));

        List<HotelView> views = service.list(owner, organization.getId());

        assertEquals(2, views.size());
        assertEquals(0, views.get(0).roomStats().activeRooms());
        assertEquals(0, views.get(0).roomStats().roomTypes());
        assertEquals(2, views.get(1).roomStats().byStatus().get(RoomStatus.OCCUPIED));
        assertEquals(5, views.get(1).roomStats().roomTypes());
    }

    private static RoomRepository.HotelRoomCount count(UUID hotelId, RoomStatus status, boolean active, long total) {
        RoomRepository.HotelRoomCount count = mock(RoomRepository.HotelRoomCount.class);
        when(count.getHotelId()).thenReturn(hotelId);
        when(count.getStatus()).thenReturn(status);
        when(count.getActive()).thenReturn(active);
        when(count.getTotal()).thenReturn(total);
        return count;
    }

    // ----- activating and deactivating -------------------------------------------------------------------------

    @Test
    void deactivatesAHotelWithNoOccupiedRoomsAndRecordsIt() {
        when(rooms.existsByHotelIdAndStatus(hotel.getId(), RoomStatus.OCCUPIED)).thenReturn(false);

        HotelView result = service.changeStatus(owner, organization.getId(), hotel.getId(), false);

        assertFalse(result.active());
        assertEquals("INACTIVE", result.status());
        assertEquals(AuditAction.HOTEL_DEACTIVATED, savedAudits().getFirst().getAction());
    }

    @Test
    void deactivationIsRefusedWhileARoomIsOccupied() {
        when(rooms.existsByHotelIdAndStatus(hotel.getId(), RoomStatus.OCCUPIED)).thenReturn(true);

        assertConflict(HotelConflictException.HOTEL_HAS_OCCUPIED_ROOMS,
                () -> service.changeStatus(owner, organization.getId(), hotel.getId(), false));

        assertTrue(hotel.isActive());
        assertTrue(savedAudits().isEmpty());
    }

    @Test
    void deactivationLocksTheHotelBeforeLookingForOccupiedRooms() {
        service.changeStatus(owner, organization.getId(), hotel.getId(), false);

        InOrder order = inOrder(hotels, rooms);
        order.verify(hotels).findByIdAndOrganizationIdForUpdate(hotel.getId(), organization.getId());
        order.verify(rooms).existsByHotelIdAndStatus(hotel.getId(), RoomStatus.OCCUPIED);
    }

    @Test
    void reactivatingDoesNotCheckRoomsAndIsAudited() {
        hotel.changeStatus(false);

        HotelView result = service.changeStatus(owner, organization.getId(), hotel.getId(), true);

        assertTrue(result.active());
        verify(rooms, never()).existsByHotelIdAndStatus(any(), any());
        assertEquals(AuditAction.HOTEL_ACTIVATED, savedAudits().getFirst().getAction());
    }

    @Test
    void askingForTheCurrentStatusChangesNothingAndWritesNoAudit() {
        service.changeStatus(owner, organization.getId(), hotel.getId(), true);
        assertTrue(hotel.isActive());
        assertTrue(savedAudits().isEmpty());
    }

    // ----- authorization -----------------------------------------------------------------------------------------

    @Test
    void aPlainMemberGets403OnEveryHotelOperation() {
        UUID member = actorWith(organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        UUID orgId = organization.getId();
        UUID hotelId = hotel.getId();

        assertStatus(HttpStatus.FORBIDDEN, () -> service.list(member, orgId));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.get(member, orgId, hotelId));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.create(member, orgId, nameOnly("New")));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.update(member, orgId, hotelId, renameOnly("New")));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.changeStatus(member, orgId, hotelId, false));
        verifyNoInteractions(hotels, organizations, rooms, roomTypes, audits);
    }

    @Test
    void anAdminCanDoEveryHotelOperation() {
        UUID admin = actorWith(organization, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        UUID orgId = organization.getId();
        when(hotels.findByOrganizationIdOrderByName(orgId)).thenReturn(List.of(hotel));

        assertEquals(1, service.list(admin, orgId).size());
        assertEquals("HTL-001", service.create(admin, orgId, nameOnly("Annex")).code());
        assertEquals(hotel.getId(), service.get(admin, orgId, hotel.getId()).id());
        assertEquals("Harbor", service.update(admin, orgId, hotel.getId(), renameOnly("Harbor")).name());
        assertFalse(service.changeStatus(admin, orgId, hotel.getId(), false).active());
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"INACTIVE", "INVITED", "SUSPENDED"})
    void nonActiveMembershipsGet404OnEveryHotelOperation(MembershipStatus status) {
        UUID actor = actorWith(organization, OrganizationRole.ORGANIZATION_OWNER, status);
        UUID orgId = organization.getId();
        UUID hotelId = hotel.getId();

        assertStatus(HttpStatus.NOT_FOUND, () -> service.list(actor, orgId));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.get(actor, orgId, hotelId));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.create(actor, orgId, nameOnly("New")));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.update(actor, orgId, hotelId, renameOnly("New")));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.changeStatus(actor, orgId, hotelId, false));
        verifyNoInteractions(hotels, organizations, rooms, roomTypes, audits);
    }

    @Test
    void anOwnerOfAnotherOrganizationGets404OnEveryHotelOperation() {
        Organization theirs = new Organization("Theirs");
        UUID actor = actorWith(theirs, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        UUID orgId = organization.getId();
        UUID hotelId = hotel.getId();

        assertStatus(HttpStatus.NOT_FOUND, () -> service.list(actor, orgId));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.get(actor, orgId, hotelId));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.create(actor, orgId, nameOnly("New")));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.update(actor, orgId, hotelId, renameOnly("New")));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.changeStatus(actor, orgId, hotelId, false));
        verifyNoInteractions(hotels, organizations, rooms, roomTypes, audits);
    }

    @Test
    void aHotelOfAnotherOrganizationCannotBeReachedThroughMyOrganizationPath() {
        Organization theirs = new Organization("Theirs");
        Hotel theirHotel = new Hotel(theirs, "HTL-001", "Their Hotel");
        stubHotel(theirHotel);   // findable only through its own organization id

        assertStatus(HttpStatus.NOT_FOUND, () -> service.get(owner, organization.getId(), theirHotel.getId()));
        assertStatus(HttpStatus.NOT_FOUND,
                () -> service.update(owner, organization.getId(), theirHotel.getId(), renameOnly("x")));
        assertStatus(HttpStatus.NOT_FOUND,
                () -> service.changeStatus(owner, organization.getId(), theirHotel.getId(), false));
        assertEquals("Their Hotel", theirHotel.getName());
        assertTrue(theirHotel.isActive());
    }

    @Test
    void createInAnUnknownOrganizationIs404WithoutTouchingHotels() {
        assertStatus(HttpStatus.NOT_FOUND, () -> service.create(UUID.randomUUID(), UUID.randomUUID(), nameOnly("x")));
        verifyNoInteractions(hotels);
    }
}
