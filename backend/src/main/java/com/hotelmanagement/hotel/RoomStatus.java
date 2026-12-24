package com.hotelmanagement.hotel;

import java.util.EnumSet;
import java.util.Set;

/**
 * The state of one room, and the only place that says which moves between states are allowed.
 *
 * <p>Two kinds of move exist:
 * <ul>
 *   <li><b>Manual</b> moves, made by an owner or admin through the API. They cover housekeeping and maintenance
 *       only: AVAILABLE, DIRTY and MAINTENANCE can be switched among each other. OCCUPIED can neither be set nor
 *       left manually.</li>
 *   <li><b>Workflow</b> moves, made by future code (check-in, check-out). A check-in moves AVAILABLE to OCCUPIED
 *       and a check-out moves OCCUPIED to DIRTY. These are not reachable from any endpoint today.</li>
 * </ul>
 */
public enum RoomStatus {
    AVAILABLE,
    OCCUPIED,
    DIRTY,
    MAINTENANCE;

    /** The states an owner or admin may move a room to by hand from this state. */
    public Set<RoomStatus> manualTargets() {
        return switch (this) {
            case AVAILABLE -> EnumSet.of(DIRTY, MAINTENANCE);
            case DIRTY -> EnumSet.of(AVAILABLE, MAINTENANCE);
            case MAINTENANCE -> EnumSet.of(AVAILABLE, DIRTY);
            case OCCUPIED -> EnumSet.noneOf(RoomStatus.class);
        };
    }

    /** The states a future check-in or check-out workflow may move a room to from this state. */
    public Set<RoomStatus> workflowTargets() {
        return switch (this) {
            case AVAILABLE -> EnumSet.of(OCCUPIED);
            case OCCUPIED -> EnumSet.of(DIRTY);
            case DIRTY, MAINTENANCE -> EnumSet.noneOf(RoomStatus.class);
        };
    }

    public boolean canMoveManuallyTo(RoomStatus target) {
        return target != null && manualTargets().contains(target);
    }

    public boolean canMoveByWorkflowTo(RoomStatus target) {
        return target != null && workflowTargets().contains(target);
    }
}
