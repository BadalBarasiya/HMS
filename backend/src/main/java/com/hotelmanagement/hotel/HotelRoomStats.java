package com.hotelmanagement.hotel;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Room counts for one hotel. {@code byStatus} counts active rooms only and always lists all four statuses;
 * retired rooms are reported separately in {@code retiredRooms}. {@code roomTypes} counts active room types.
 */
public record HotelRoomStats(long activeRooms, long retiredRooms, Map<RoomStatus, Long> byStatus, long roomTypes) {

    public static HotelRoomStats of(List<RoomRepository.HotelRoomCount> counts, long activeRoomTypes) {
        Map<RoomStatus, Long> byStatus = new EnumMap<>(RoomStatus.class);
        for (RoomStatus status : RoomStatus.values()) {
            byStatus.put(status, 0L);
        }
        long active = 0;
        long retired = 0;
        for (RoomRepository.HotelRoomCount count : counts) {
            if (Boolean.TRUE.equals(count.getActive())) {
                active += count.getTotal();
                byStatus.merge(count.getStatus(), count.getTotal(), Long::sum);
            } else {
                retired += count.getTotal();
            }
        }
        return new HotelRoomStats(active, retired, byStatus, activeRoomTypes);
    }
}
