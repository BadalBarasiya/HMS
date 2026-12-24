package com.hotelmanagement.hotel;

/** A room cannot move from its current status to the requested one. Mapped to 409 with a stable code. */
public class InvalidRoomStatusTransitionException extends RuntimeException {

    private final RoomStatus from;
    private final RoomStatus to;

    public InvalidRoomStatusTransitionException(RoomStatus from, RoomStatus to) {
        super("Room status cannot change from " + from + " to " + to);
        this.from = from;
        this.to = to;
    }

    public RoomStatus getFrom() { return from; }
    public RoomStatus getTo() { return to; }
}
