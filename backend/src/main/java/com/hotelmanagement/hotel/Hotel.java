package com.hotelmanagement.hotel;

import com.hotelmanagement.organization.Organization;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "hotels")
public class Hotel {
    @Id private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;
    @Column(nullable = false, length = 160) private String name;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    @Column(nullable = false) private boolean active;

    protected Hotel() {}
    public Hotel(Organization organization, String name) {
        this.id = UUID.randomUUID();
        this.organization = organization;
        this.name = name;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
        this.active = true;
    }
    public UUID getId() { return id; }
    public Organization getOrganization() { return organization; }
    public String getName() { return name; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public boolean isActive() { return active; }
    public void rename(String name) { this.name = name; this.updatedAt = Instant.now(); }
    public void changeStatus(boolean active) { this.active = active; this.updatedAt = Instant.now(); }
}
