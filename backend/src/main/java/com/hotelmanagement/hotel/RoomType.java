package com.hotelmanagement.hotel;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A kind of room a hotel sells, defined by the hotel itself (nothing is hardcoded): a name, an optional category,
 * the beds in it, and how many guests it takes. The bed layout and the guest limit are separate facts: a room with
 * one double bed may take two or three guests.
 */
@Entity
@Table(name = "room_types")
public class RoomType {
    @Id private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "hotel_id", nullable = false, updatable = false)
    private Hotel hotel;
    @Column(nullable = false, length = 120) private String name;
    @Column(length = 60) private String category;
    @Column(length = 1000) private String description;
    @Column(name = "max_guests", nullable = false) private int maxGuests;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private List<String> amenities = new ArrayList<>();

    /** Bed type code (SINGLE, DOUBLE, QUEEN, KING, SOFA_BED, ...) to how many of that bed the room has. */
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "room_type_beds", joinColumns = @JoinColumn(name = "room_type_id"))
    @MapKeyColumn(name = "bed_type", length = 40)
    @Column(name = "quantity", nullable = false)
    private Map<String, Integer> beds = new LinkedHashMap<>();

    @Column(nullable = false) private boolean active;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected RoomType() {}

    public RoomType(Hotel hotel, String name) {
        this.id = UUID.randomUUID();
        this.hotel = hotel;
        this.name = name;
        this.active = true;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public UUID getId() { return id; }
    public Hotel getHotel() { return hotel; }
    public String getName() { return name; }
    public String getCategory() { return category; }
    public String getDescription() { return description; }
    public int getMaxGuests() { return maxGuests; }
    /** A read-only copy, in the order stored. */
    public List<String> getAmenities() { return amenities == null ? List.of() : List.copyOf(amenities); }
    /** A read-only view of the bed layout. */
    public Map<String, Integer> getBeds() { return Collections.unmodifiableMap(beds); }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    /** Replaces the whole definition at once. The caller has already validated and normalized every value. */
    public void define(
            String name, String category, String description, int maxGuests,
            List<String> amenities, Map<String, Integer> beds) {
        this.name = name;
        this.category = category;
        this.description = description;
        this.maxGuests = maxGuests;
        this.amenities = new ArrayList<>(amenities);
        this.beds.clear();
        this.beds.putAll(beds);
        this.updatedAt = Instant.now();
    }

    public void changeStatus(boolean active) { this.active = active; this.updatedAt = Instant.now(); }
}
