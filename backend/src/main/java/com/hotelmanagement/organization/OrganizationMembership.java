package com.hotelmanagement.organization;

import com.hotelmanagement.user.User;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "organization_memberships", uniqueConstraints =
        @UniqueConstraint(name = "organization_memberships_user_org_unique", columnNames = {"user_id", "organization_id"}))
public class OrganizationMembership {
    @Id private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    @NotNull
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false)
    @NotNull
    private Organization organization;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    @NotNull
    private OrganizationRole role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @NotNull
    private MembershipStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    @NotNull
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    @NotNull
    private Instant updatedAt;

    protected OrganizationMembership() {}

    @PreUpdate
    private void updateTimestamp() {
        this.updatedAt = Instant.now();
    }

    public OrganizationMembership(User user, Organization organization, OrganizationRole role, MembershipStatus status) {
        this.id = UUID.randomUUID();
        this.user = Objects.requireNonNull(user);
        this.organization = Objects.requireNonNull(organization);
        this.role = Objects.requireNonNull(role);
        this.status = Objects.requireNonNull(status);
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public UUID getId() { return id; }
    public User getUser() { return user; }
    public Organization getOrganization() { return organization; }
    public OrganizationRole getRole() { return role; }
    public MembershipStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void changeRole(OrganizationRole role) { this.role = Objects.requireNonNull(role); }
    public void changeStatus(MembershipStatus status) { this.status = Objects.requireNonNull(status); }
}
