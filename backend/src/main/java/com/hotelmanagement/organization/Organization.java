package com.hotelmanagement.organization;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "organizations")
public class Organization {
    @Id private UUID id;
    @Column(nullable = false, length = 160) private String name;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    /** The number of the last hotel code handed out (HTL-nnn). Only changed while this row is locked. */
    @Column(name = "hotel_code_seq", nullable = false) private int hotelCodeSeq;

    protected Organization() {}
    public Organization(String name) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }
    public UUID getId() { return id; }
    public String getName() { return name; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public int getHotelCodeSeq() { return hotelCodeSeq; }

    /**
     * Hands out the next hotel code number. The caller must hold this organization's row lock
     * ({@code OrganizationRepository.findByIdForUpdate}) and save the new hotel in the same transaction, so two
     * simultaneous creations cannot receive the same number and a failed creation does not use one up.
     */
    public int nextHotelCodeNumber() { return ++hotelCodeSeq; }

    public void rename(String name) { this.name = name; this.updatedAt = Instant.now(); }
}
