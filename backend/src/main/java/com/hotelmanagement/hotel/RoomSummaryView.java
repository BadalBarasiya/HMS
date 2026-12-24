package com.hotelmanagement.hotel;

import java.util.List;
import java.util.Map;

/**
 * Counts of a hotel's active rooms: by status and grouped by floor. Floors that differ only in letter case are one
 * group; {@code floor} is null for rooms with no floor.
 */
public record RoomSummaryView(long totalRooms, Map<RoomStatus, Long> byStatus, List<FloorGroup> floors) {

    public record FloorGroup(String floor, long rooms) {}
}
