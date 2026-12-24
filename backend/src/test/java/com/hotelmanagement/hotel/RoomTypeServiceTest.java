package com.hotelmanagement.hotel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;

class RoomTypeServiceTest extends HotelServiceTestBase {

    private RoomTypeService service;

    @BeforeEach
    void setUp() {
        service = new RoomTypeService(roomTypes, audits, locator);
        when(roomTypes.save(any(RoomType.class))).thenAnswer(call -> call.getArgument(0));
    }

    private static RoomTypeRequest request(String name, int maxGuests, RoomTypeRequest.BedRequest... beds) {
        return new RoomTypeRequest(name, "Deluxe", "Sea view", maxGuests, List.of("WiFi", "TV"), List.of(beds));
    }

    private static RoomTypeRequest.BedRequest bed(String type, int quantity) {
        return new RoomTypeRequest.BedRequest(type, quantity);
    }

    private RoomType existing(String name) {
        RoomType type = new RoomType(hotel, name);
        type.define(name, null, null, 2, List.of(), java.util.Map.of("DOUBLE", 1));
        when(roomTypes.findByIdAndHotelId(type.getId(), hotel.getId())).thenReturn(Optional.of(type));
        return type;
    }

    // ----- create ----------------------------------------------------------------------------------------------

    @Test
    void createStoresTheDefinitionWithGuestLimitSeparateFromTheBeds() {
        RoomTypeView view = service.create(owner, organization.getId(), hotel.getId(),
                request("  Family Room ", 5, bed("double", 1), bed("single", 2)));

        assertEquals("Family Room", view.name());
        assertEquals(5, view.maxGuests());
        assertEquals(List.of(new RoomTypeView.Bed("DOUBLE", 1), new RoomTypeView.Bed("SINGLE", 2)), view.beds());
        assertEquals(List.of("WiFi", "TV"), view.amenities());
        assertEquals("Deluxe", view.category());
        assertTrue(view.active());
        assertEquals(hotel.getId(), view.hotelId());
    }

    @Test
    void createNormalizesCustomBedTypesAndRejectsDuplicatesAfterNormalizing() {
        RoomTypeView view = service.create(owner, organization.getId(), hotel.getId(),
                request("Loft", 3, bed(" sofa bed ", 1), bed("Bunk-Bed", 2)));
        assertEquals(List.of(new RoomTypeView.Bed("BUNK_BED", 2), new RoomTypeView.Bed("SOFA_BED", 1)), view.beds());

        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(owner, organization.getId(), hotel.getId(),
                request("Twin", 2, bed("single", 1), bed("SINGLE", 1))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1bed", "bed!", "   ", "\u00a0", "ÄBED"})
    void createRejectsInvalidBedTypes(String bedType) {
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(owner, organization.getId(), hotel.getId(),
                request("Odd", 2, bed(bedType, 1))));
        verify(roomTypes, never()).save(any());
    }

    @Test
    void createDropsDuplicateAmenitiesAndRejectsBlankOnes() {
        RoomTypeView view = service.create(owner, organization.getId(), hotel.getId(), new RoomTypeRequest(
                "Std", null, null, 2, List.of("WiFi", " wifi ", "TV"), List.of(bed("DOUBLE", 1))));
        assertEquals(List.of("WiFi", "TV"), view.amenities());
        assertNull(view.category());

        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(owner, organization.getId(), hotel.getId(),
                new RoomTypeRequest("Std2", null, null, 2, List.of("WiFi", "\t"), List.of(bed("DOUBLE", 1)))));
    }

    @Test
    void createRejectsABlankNameAndADuplicateName() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(owner, organization.getId(), hotel.getId(),
                request("\u00a0 ", 2, bed("DOUBLE", 1))));

        when(roomTypes.existsByHotelAndName(hotel.getId(), "Deluxe")).thenReturn(true);
        assertConflict(HotelConflictException.ROOM_TYPE_NAME_ALREADY_EXISTS, () -> service.create(
                owner, organization.getId(), hotel.getId(), request("Deluxe", 2, bed("DOUBLE", 1))));
        verify(roomTypes, never()).save(any());
    }

    @Test
    void createLocksTheHotelAndWritesOneAuditEvent() {
        RoomTypeView view = service.create(owner, organization.getId(), hotel.getId(),
                request("Suite", 4, bed("KING", 1)));

        InOrder order = inOrder(hotels, roomTypes);
        order.verify(hotels).findByIdAndOrganizationIdForUpdate(hotel.getId(), organization.getId());
        order.verify(roomTypes).existsByHotelAndName(hotel.getId(), "Suite");
        List<AuditEvent> events = savedAudits();
        assertEquals(1, events.size());
        assertEquals(AuditAction.ROOM_TYPE_CREATED, events.getFirst().getAction());
        assertEquals(AuditSubjectType.ROOM_TYPE, events.getFirst().getSubjectType());
        assertEquals(view.id(), events.getFirst().getSubjectId());
        assertEquals(owner, events.getFirst().getActorUserId());
        assertEquals(hotel.getId().toString(), events.getFirst().getDetails().get("hotelId"));
    }

    @Test
    void anInactiveHotelRefusesRoomTypeWrites() {
        hotel.changeStatus(false);
        assertConflict(HotelConflictException.HOTEL_INACTIVE, () -> service.create(
                owner, organization.getId(), hotel.getId(), request("Suite", 4, bed("KING", 1))));
        verify(roomTypes, never()).save(any());
    }

    // ----- update ----------------------------------------------------------------------------------------------

    @Test
    void updateReplacesTheWholeDefinitionIncludingTheBeds() {
        RoomType type = existing("Standard");

        RoomTypeView view = service.update(owner, organization.getId(), hotel.getId(), type.getId(),
                request("Standard Plus", 3, bed("QUEEN", 1), bed("SINGLE", 1)));

        assertEquals("Standard Plus", view.name());
        assertEquals(3, view.maxGuests());
        assertEquals(List.of(new RoomTypeView.Bed("QUEEN", 1), new RoomTypeView.Bed("SINGLE", 1)), view.beds());
        assertFalse(type.getBeds().containsKey("DOUBLE"));
        assertEquals(AuditAction.ROOM_TYPE_UPDATED, savedAudits().getFirst().getAction());
    }

    @Test
    void updateRefusesANameAnotherTypeOfTheHotelUses() {
        RoomType type = existing("Standard");
        when(roomTypes.existsByHotelAndNameExcluding(hotel.getId(), "Deluxe", type.getId())).thenReturn(true);

        assertConflict(HotelConflictException.ROOM_TYPE_NAME_ALREADY_EXISTS, () -> service.update(
                owner, organization.getId(), hotel.getId(), type.getId(), request("Deluxe", 2, bed("DOUBLE", 1))));
        assertEquals("Standard", type.getName());
    }

    @Test
    void aRoomTypeOfAnotherHotelIs404() {
        assertStatus(HttpStatus.NOT_FOUND, () -> service.update(
                owner, organization.getId(), hotel.getId(), UUID.randomUUID(), request("X", 2, bed("DOUBLE", 1))));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.get(owner, organization.getId(), hotel.getId(), UUID.randomUUID()));
        assertStatus(HttpStatus.NOT_FOUND,
                () -> service.changeActive(owner, organization.getId(), hotel.getId(), UUID.randomUUID(), false));
    }

    // ----- activate and deactivate -------------------------------------------------------------------------------

    @Test
    void deactivateAndReactivateAreAuditedAndTheCurrentStateIsANoOp() {
        RoomType type = existing("Standard");

        assertFalse(service.changeActive(owner, organization.getId(), hotel.getId(), type.getId(), false).active());
        assertTrue(service.changeActive(owner, organization.getId(), hotel.getId(), type.getId(), true).active());
        service.changeActive(owner, organization.getId(), hotel.getId(), type.getId(), true);

        List<AuditEvent> events = savedAudits();
        assertEquals(2, events.size());
        assertEquals(AuditAction.ROOM_TYPE_DEACTIVATED, events.get(0).getAction());
        assertEquals(AuditAction.ROOM_TYPE_ACTIVATED, events.get(1).getAction());
    }

    // ----- reading and authorization ----------------------------------------------------------------------------------

    @Test
    void listCanFilterByActive() {
        RoomType on = existing("A");
        RoomType off = existing("B");
        off.changeStatus(false);
        when(roomTypes.findByHotelIdOrderByName(hotel.getId())).thenReturn(List.of(on, off));

        assertEquals(2, service.list(owner, organization.getId(), hotel.getId(), null).size());
        assertEquals(List.of("A"), service.list(owner, organization.getId(), hotel.getId(), true).stream().map(RoomTypeView::name).toList());
        assertEquals(List.of("B"), service.list(owner, organization.getId(), hotel.getId(), false).stream().map(RoomTypeView::name).toList());
    }

    @Test
    void aPlainMemberAndOutsidersAreRefusedBeforeAnyDataIsTouched() {
        UUID member = actorWith(organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        UUID outsider = actorWith(new Organization("Theirs"), OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        UUID orgId = organization.getId();
        UUID hotelId = hotel.getId();
        RoomTypeRequest body = request("X", 2, bed("DOUBLE", 1));

        assertStatus(HttpStatus.FORBIDDEN, () -> service.list(member, orgId, hotelId, null));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.create(member, orgId, hotelId, body));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.update(member, orgId, hotelId, UUID.randomUUID(), body));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.changeActive(member, orgId, hotelId, UUID.randomUUID(), false));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.list(outsider, orgId, hotelId, null));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.create(outsider, orgId, hotelId, body));
        verifyNoInteractions(hotels, roomTypes, audits);
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"INACTIVE", "INVITED", "SUSPENDED"})
    void nonActiveMembershipsGet404(MembershipStatus status) {
        UUID actor = actorWith(organization, OrganizationRole.ORGANIZATION_ADMIN, status);
        assertStatus(HttpStatus.NOT_FOUND, () -> service.list(actor, organization.getId(), hotel.getId(), null));
        verifyNoInteractions(roomTypes, audits);
    }

    @Test
    void aHotelOfAnotherOrganizationIs404() {
        Hotel theirs = new Hotel(new Organization("Theirs"), "HTL-001", "Theirs");
        stubHotel(theirs);
        assertStatus(HttpStatus.NOT_FOUND, () -> service.list(owner, organization.getId(), theirs.getId(), null));
        verifyNoInteractions(roomTypes);
    }
}
