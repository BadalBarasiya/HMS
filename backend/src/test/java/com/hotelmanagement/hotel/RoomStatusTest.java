package com.hotelmanagement.hotel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class RoomStatusTest {

    @Test
    void manualMovesAreExactlyTheHousekeepingAndMaintenanceOnes() {
        assertEquals(EnumSet.of(RoomStatus.DIRTY, RoomStatus.MAINTENANCE), RoomStatus.AVAILABLE.manualTargets());
        assertEquals(EnumSet.of(RoomStatus.AVAILABLE, RoomStatus.MAINTENANCE), RoomStatus.DIRTY.manualTargets());
        assertEquals(EnumSet.of(RoomStatus.AVAILABLE, RoomStatus.DIRTY), RoomStatus.MAINTENANCE.manualTargets());
        assertTrue(RoomStatus.OCCUPIED.manualTargets().isEmpty());
    }

    @ParameterizedTest
    @EnumSource(RoomStatus.class)
    void occupiedCanNeverBeSetByHand(RoomStatus from) {
        assertFalse(from.canMoveManuallyTo(RoomStatus.OCCUPIED));
    }

    @ParameterizedTest
    @EnumSource(RoomStatus.class)
    void aStatusCannotMoveToItselfOrToNull(RoomStatus from) {
        assertFalse(from.canMoveManuallyTo(from));
        assertFalse(from.canMoveManuallyTo(null));
        assertFalse(from.canMoveByWorkflowTo(from));
    }

    @Test
    void workflowMovesAreCheckInAndCheckOutOnly() {
        assertEquals(EnumSet.of(RoomStatus.OCCUPIED), RoomStatus.AVAILABLE.workflowTargets());
        assertEquals(EnumSet.of(RoomStatus.DIRTY), RoomStatus.OCCUPIED.workflowTargets());
        assertTrue(RoomStatus.DIRTY.workflowTargets().isEmpty());
        assertTrue(RoomStatus.MAINTENANCE.workflowTargets().isEmpty());
    }

    @Test
    void roomEnforcesTheTableForManualAndWorkflowMoves() {
        Hotel hotel = new Hotel(new com.hotelmanagement.organization.Organization("Acme"), "HTL-001", "H");
        RoomType type = new RoomType(hotel, "Standard");
        Room room = new Room(hotel, type, "101", null, null);
        assertEquals(RoomStatus.AVAILABLE, room.getStatus());

        assertThrows(InvalidRoomStatusTransitionException.class, () -> room.changeStatusManually(RoomStatus.OCCUPIED));
        room.changeStatusManually(RoomStatus.DIRTY);
        room.changeStatusManually(RoomStatus.MAINTENANCE);
        room.changeStatusManually(RoomStatus.AVAILABLE);

        room.changeStatusByWorkflow(RoomStatus.OCCUPIED);
        assertThrows(InvalidRoomStatusTransitionException.class, () -> room.changeStatusManually(RoomStatus.AVAILABLE));
        assertThrows(InvalidRoomStatusTransitionException.class, () -> room.changeStatusManually(RoomStatus.DIRTY));
        room.changeStatusByWorkflow(RoomStatus.DIRTY);
        assertEquals(RoomStatus.DIRTY, room.getStatus());
    }
}
