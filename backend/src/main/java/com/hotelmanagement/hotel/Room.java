package com.hotelmanagement.hotel;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * One physical room of a hotel.
 *
 * <p>The room number is free text chosen by the hotel and unique within the hotel; the floor is an optional free-text
 * label. A room is never deleted: setting {@code active} to false retires it and keeps its history. The database
 * guarantees the room type belongs to the same hotel (composite foreign key). {@code version} makes two
 * simultaneous changes to the same room fail instead of silently overwriting each other.
 */
@Entity
@Table(name = "rooms")
public class Room {
    @Id private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "hotel_id", nullable = false, updatable = false)
    private Hotel hotel;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "room_type_id", nullable = false)
    private RoomType roomType;
    @Column(name = "room_number", nullable = false, length = 20) private String roomNumber;
    @Column(length = 50) private String floor;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private RoomStatus status;
    @Column(nullable = false) private boolean active;
    @Column(length = 1000) private String notes;
    @Version private Long version;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected Room() {}

    /** The caller has already stripped {@code roomNumber} and {@code floor} (see {@link HotelText}). */
    public Room(Hotel hotel, RoomType roomType, String roomNumber, String floor, String notes) {
        this.id = UUID.randomUUID();
        this.hotel = hotel;
        this.roomType = roomType;
        this.roomNumber = roomNumber;
        this.floor = floor;
        this.notes = notes;
        this.status = RoomStatus.AVAILABLE;
        this.active = true;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public UUID getId() { return id; }
    public Hotel getHotel() { return hotel; }
    public RoomType getRoomType() { return roomType; }
    public String getRoomNumber() { return roomNumber; }
    public String getFloor() { return floor; }
    public RoomStatus getStatus() { return status; }
    public boolean isActive() { return active; }
    public String getNotes() { return notes; }
    public Long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    /** Changes the editable details. Status and active state have their own methods. */
    public void edit(RoomType roomType, String roomNumber, String floor, String notes) {
        this.roomType = roomType;
        this.roomNumber = roomNumber;
        this.floor = floor;
        this.notes = notes;
        this.updatedAt = Instant.now();
    }

    /** A manual housekeeping or maintenance change. Refused unless {@link RoomStatus#canMoveManuallyTo} allows it. */
    public void changeStatusManually(RoomStatus target) {
        if (!status.canMoveManuallyTo(target)) {
            throw new InvalidRoomStatusTransitionException(status, target);
        }
        this.status = target;
        this.updatedAt = Instant.now();
    }

    /** For the future check-in and check-out workflows only; no endpoint calls it. */
    public void changeStatusByWorkflow(RoomStatus target) {
        if (!status.canMoveByWorkflowTo(target)) {
            throw new InvalidRoomStatusTransitionException(status, target);
        }
        this.status = target;
        this.updatedAt = Instant.now();
    }

    public void changeActive(boolean active) { this.active = active; this.updatedAt = Instant.now(); }
}
