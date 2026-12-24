package com.hotelmanagement.hotel;

/**
 * A hotel, room type or room request that is valid in itself but clashes with the current state (a duplicate name,
 * an inactive hotel, an occupied room). Mapped to 409 with {@link #getCode()} as the stable machine-readable code.
 * The message is fixed text chosen here, never user input.
 */
public class HotelConflictException extends RuntimeException {

    public static final String HOTEL_INACTIVE = "HOTEL_INACTIVE";
    public static final String HOTEL_HAS_OCCUPIED_ROOMS = "HOTEL_HAS_OCCUPIED_ROOMS";
    public static final String ROOM_TYPE_NAME_ALREADY_EXISTS = "ROOM_TYPE_NAME_ALREADY_EXISTS";
    public static final String ROOM_TYPE_INACTIVE = "ROOM_TYPE_INACTIVE";
    public static final String ROOM_NUMBER_ALREADY_EXISTS = "ROOM_NUMBER_ALREADY_EXISTS";
    public static final String ROOM_INACTIVE = "ROOM_INACTIVE";
    public static final String ROOM_OCCUPIED = "ROOM_OCCUPIED";
    public static final String ROOM_VERSION_CONFLICT = "ROOM_VERSION_CONFLICT";

    private final String code;

    private HotelConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() { return code; }

    public static HotelConflictException hotelInactive() {
        return new HotelConflictException(HOTEL_INACTIVE, "This hotel is inactive. Activate it to make changes.");
    }

    public static HotelConflictException hotelHasOccupiedRooms() {
        return new HotelConflictException(HOTEL_HAS_OCCUPIED_ROOMS,
                "This hotel cannot be deactivated while it has occupied rooms");
    }

    public static HotelConflictException roomTypeNameExists() {
        return new HotelConflictException(ROOM_TYPE_NAME_ALREADY_EXISTS,
                "This hotel already has a room type with that name");
    }

    public static HotelConflictException roomTypeInactive() {
        return new HotelConflictException(ROOM_TYPE_INACTIVE, "This room type is inactive");
    }

    public static HotelConflictException roomNumberExists() {
        return new HotelConflictException(ROOM_NUMBER_ALREADY_EXISTS,
                "This hotel already has a room with that number");
    }

    public static HotelConflictException roomInactive() {
        return new HotelConflictException(ROOM_INACTIVE, "This room is inactive");
    }

    public static HotelConflictException roomVersionConflict() {
        return new HotelConflictException(ROOM_VERSION_CONFLICT,
                "This room was changed by someone else. Reload it and try again.");
    }

    public static HotelConflictException roomOccupied() {
        return new HotelConflictException(ROOM_OCCUPIED, "This room is occupied");
    }
}
