package com.hotelmanagement.hotel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.hotelmanagement.organization.MembershipStatus;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationRole;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/** The hotel lock: authorization first, then the bounded wait, then the row lock; reads take neither. */
class HotelLocatorTest extends HotelServiceTestBase {

    @Test
    void aWriteSetsTheTimeoutAndThenLocksTheHotelRow() {
        Hotel found = locator.lockForWrite(owner, organization.getId(), hotel.getId(), true);

        assertSame(hotel, found);
        InOrder order = inOrder(lockTimeout, hotels);
        order.verify(lockTimeout).applyToCurrentTransaction();
        order.verify(hotels).findByIdAndOrganizationIdForUpdate(hotel.getId(), organization.getId());
    }

    @Test
    void aReadTakesNeitherTheTimeoutNorTheLock() {
        assertSame(hotel, locator.forRead(owner, organization.getId(), hotel.getId()));

        verifyNoInteractions(lockTimeout);
        verify(hotels, never()).findByIdAndOrganizationIdForUpdate(any(), any());
    }

    @Test
    void anUnauthorizedActorNeverReachesTheTimeoutOrTheLock() {
        UUID member = actorWith(organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        UUID outsider = actorWith(new Organization("Theirs"), OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);

        assertStatus(HttpStatus.FORBIDDEN, () -> locator.lockForWrite(member, organization.getId(), hotel.getId(), true));
        assertStatus(HttpStatus.NOT_FOUND, () -> locator.lockForWrite(outsider, organization.getId(), hotel.getId(), true));

        verifyNoInteractions(lockTimeout);
        verify(hotels, never()).findByIdAndOrganizationIdForUpdate(any(), any());
    }

    @Test
    void aHotelOfAnotherOrganizationIsNotFoundEvenForAnOwnerOfThatOrganization() {
        Organization theirs = new Organization("Theirs");
        UUID theirOwner = actorWith(theirs, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);

        // Their owner, but my organization's hotel id under their organization id: not found.
        assertStatus(HttpStatus.NOT_FOUND, () -> locator.lockForWrite(theirOwner, theirs.getId(), hotel.getId(), true));
        assertStatus(HttpStatus.NOT_FOUND, () -> locator.forRead(theirOwner, theirs.getId(), hotel.getId()));
    }

    @Test
    void anInactiveHotelIsRefusedOnlyWhenTheWriteNeedsAnActiveHotel() {
        hotel.changeStatus(false);

        assertConflict(HotelConflictException.HOTEL_INACTIVE,
                () -> locator.lockForWrite(owner, organization.getId(), hotel.getId(), true));
        assertSame(hotel, locator.lockForWrite(owner, organization.getId(), hotel.getId(), false));
    }

    // ----- lock timeout ------------------------------------------------------------------------------------------------

    @Test
    void aLockWaitThatTimesOutBecomesAHotelBusyErrorWithNoDatabaseDetail() {
        when(hotels.findByIdAndOrganizationIdForUpdate(hotel.getId(), organization.getId()))
                .thenThrow(new CannotAcquireLockException(
                        "could not obtain lock on row in relation \"hotels\"; SQL [select ... for update]"));

        HotelBusyException busy = assertThrows(HotelBusyException.class,
                () -> locator.lockForWrite(owner, organization.getId(), hotel.getId(), true));

        assertEquals("HOTEL_BUSY", HotelBusyException.CODE);
        assertFalse(busy.getMessage().contains("relation"));
        assertFalse(busy.getMessage().contains("SQL"));
        assertTrue(busy.getCause() instanceof CannotAcquireLockException);
    }

    @Test
    void otherPessimisticLockFailuresOnTheHotelRowAreAlsoRetryableBusyErrors() {
        for (PessimisticLockingFailureException failure : List.of(
                new PessimisticLockingFailureException("lock"), new DeadlockLoserDataAccessException("deadlock", null))) {
            // doThrow: re-stubbing with when(...) would call the mock, which already throws the previous failure.
            doThrow(failure).when(hotels).findByIdAndOrganizationIdForUpdate(hotel.getId(), organization.getId());
            HotelBusyException busy = assertThrows(HotelBusyException.class,
                    () -> locator.lockForWrite(owner, organization.getId(), hotel.getId(), true));
            assertSame(failure, busy.getCause());
        }
    }

    @Test
    void aFailureThatIsNotALockFailureIsNotHiddenAsBusy() {
        when(hotels.findByIdAndOrganizationIdForUpdate(hotel.getId(), organization.getId()))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("constraint"));

        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> locator.lockForWrite(owner, organization.getId(), hotel.getId(), true));
    }

    // ----- every hotel write goes through the timeout lock -----------------------------------------------------------

    @Test
    void everyKindOfHotelWriteSetsTheTimeoutAndCreatingAHotelDoesNot() {
        UUID orgId = organization.getId();
        UUID hotelId = hotel.getId();
        HotelService hotelService = new HotelService(organizations, hotels, rooms, roomTypes, audits, access, locator);
        RoomTypeService typeService = new RoomTypeService(roomTypes, audits, locator);
        RoomService roomService = new RoomService(rooms, roomTypes, audits, locator);
        RoomType type = new RoomType(hotel, "Standard");
        type.define("Standard", null, null, 2, List.of(), Map.of("DOUBLE", 1));
        when(roomTypes.findByIdAndHotelId(type.getId(), hotelId)).thenReturn(Optional.of(type));
        Room room = new Room(hotel, type, "101", null, null);
        ReflectionTestUtils.setField(room, "version", 0L);
        when(rooms.findByIdAndHotelId(room.getId(), hotelId)).thenReturn(Optional.of(room));

        hotelService.update(owner, orgId, hotelId, new UpdateHotelRequest("Harbor", null, null, null, null, null, null, null, null));
        hotelService.changeStatus(owner, orgId, hotelId, false);
        hotelService.changeStatus(owner, orgId, hotelId, true);
        typeService.create(owner, orgId, hotelId, new RoomTypeRequest(
                "Suite", null, null, 2, List.of(), List.of(new RoomTypeRequest.BedRequest("KING", 1))));
        roomService.create(owner, orgId, hotelId, new RoomRequest(type.getId(), "102", null, null));
        roomService.update(owner, orgId, hotelId, room.getId(), new RoomUpdateRequest(0L, type.getId(), "101", "2", null));
        roomService.changeStatus(owner, orgId, hotelId, room.getId(), RoomStatus.DIRTY);
        roomService.changeActive(owner, orgId, hotelId, room.getId(), false);
        typeService.changeActive(owner, orgId, hotelId, type.getId(), false);
        verify(lockTimeout, times(9)).applyToCurrentTransaction();

        // Creating a hotel locks the organization row instead; it does not lock a hotel row.
        when(organizations.findByIdForUpdate(orgId)).thenReturn(Optional.of(organization));
        hotelService.create(owner, orgId, new CreateHotelRequest("New", null, null, null, null, null, null, null, null));
        verify(lockTimeout, times(9)).applyToCurrentTransaction();
    }
}
