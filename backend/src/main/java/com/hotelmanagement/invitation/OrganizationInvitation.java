package com.hotelmanagement.invitation;

import com.hotelmanagement.common.TimingPolicy;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationMembership;
import com.hotelmanagement.organization.OrganizationRole;
import com.hotelmanagement.user.User;
import jakarta.persistence.*;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * An invitation for one registered user to join one organization in one role.
 *
 * <p>This class is the single state machine for invitations. Every method takes the current time as a
 * parameter so behavior is deterministic and testable. <b>The stored {@code expiresAt} timestamp is the
 * only authority on expiry:</b> an invitation stored as PENDING whose expiry has been reached is expired,
 * whatever its status column says. Accept and decline therefore always check the timestamp, and the
 * database has a CHECK that refuses an ACCEPTED row closed at or after its expiry.
 *
 * <p>Allowed transitions: PENDING to ACCEPTED, DECLINED, CANCELLED or EXPIRED; PENDING to PENDING by
 * resend. ACCEPTED, DECLINED, CANCELLED and EXPIRED are final. Who may trigger a transition is decided by
 * the service layer, not here.
 *
 * <p>CANCELLED has two forms: cancelled by a user ({@link #cancel}, which records that user) and cancelled
 * by the system ({@link #cancelBySystem}, which records no user, so {@code cancelledBy} stays null). The
 * system never uses a stand-in user.
 */
@Entity
@Table(name = "organization_invitations")
public class OrganizationInvitation {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invited_user_id", nullable = false)
    private User invitedUser;

    /** The invited user's email when the invitation was sent; accept requires it to still match. */
    @Column(name = "invited_email", nullable = false, length = 255)
    private String invitedEmail;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 32)
    private OrganizationRole role;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private InvitationStatus status;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invited_by_user_id", nullable = false)
    private User invitedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_sent_at", nullable = false)
    private Instant lastSentAt;

    @Column(name = "send_count", nullable = false)
    private int sendCount;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by_user_id")
    private User cancelledBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "membership_id")
    private OrganizationMembership membership;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OrganizationInvitation() {}

    private OrganizationInvitation(
            Organization organization, User invitedUser, OrganizationRole role, User invitedBy, Instant now) {
        this.id = UUID.randomUUID();
        this.organization = organization;
        this.invitedUser = invitedUser;
        this.invitedEmail = invitedUser.getEmail().trim().toLowerCase(Locale.ROOT);
        this.role = role;
        this.status = InvitationStatus.PENDING;
        this.invitedBy = invitedBy;
        this.createdAt = now;
        this.lastSentAt = now;
        this.sendCount = 1;
        this.expiresAt = now.plus(TimingPolicy.INVITATION_EXPIRY);
        this.updatedAt = now;
    }

    /** Creates a new PENDING invitation, sent at {@code now}, valid for the agreed expiry period. */
    public static OrganizationInvitation create(
            Organization organization, User invitedUser, OrganizationRole role, User invitedBy, Instant now) {
        Objects.requireNonNull(organization, "organization");
        Objects.requireNonNull(invitedUser, "invitedUser");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(invitedBy, "invitedBy");
        Objects.requireNonNull(now, "now");
        if (invitedUser.getId().equals(invitedBy.getId())) {
            throw new IllegalArgumentException("A user cannot invite themselves");
        }
        return new OrganizationInvitation(organization, invitedUser, role, invitedBy, now);
    }

    // ----- state ---------------------------------------------------------------------------------

    /**
     * The real status at {@code now}. A stored PENDING invitation whose expiry has been reached is
     * EXPIRED, even though nothing has written that to the database. Expiry is inclusive: at exactly
     * {@code expiresAt} the invitation is already expired.
     */
    public InvitationStatus effectiveStatus(Instant now) {
        Objects.requireNonNull(now, "now");
        if (status == InvitationStatus.PENDING && !now.isBefore(expiresAt)) {
            return InvitationStatus.EXPIRED;
        }
        return status;
    }

    /** True only while the invitation can still be accepted or declined. */
    public boolean isLive(Instant now) {
        return effectiveStatus(now) == InvitationStatus.PENDING;
    }

    // ----- transitions -----------------------------------------------------------------------------

    /**
     * Accepts the invitation. {@code membership} is the ACTIVE membership created for the invited user
     * in the same transaction; it must belong to this invitation's user and organization with its role.
     *
     * @throws InvitationExpiredException    if the expiry time has been reached (even if still stored PENDING)
     * @throws InvitationNotPendingException if the invitation was already closed
     */
    public void accept(Instant now, OrganizationMembership membership) {
        Objects.requireNonNull(membership, "membership");
        requireLive(now);
        if (!Objects.equals(membership.getUser().getId(), invitedUser.getId())
                || !Objects.equals(membership.getOrganization().getId(), organization.getId())
                || membership.getRole() != role) {
            throw new IllegalArgumentException("The membership does not match this invitation");
        }
        this.status = InvitationStatus.ACCEPTED;
        this.closedAt = now;
        this.membership = membership;
        this.updatedAt = now;
    }

    /**
     * Declines the invitation.
     *
     * @throws InvitationExpiredException    if the expiry time has been reached
     * @throws InvitationNotPendingException if the invitation was already closed
     */
    public void decline(Instant now) {
        requireLive(now);
        this.status = InvitationStatus.DECLINED;
        this.closedAt = now;
        this.updatedAt = now;
    }

    /**
     * Cancels the invitation on behalf of a manager. Cancelling is allowed even after the expiry time has
     * passed (while the stored status is still PENDING), so a manager can tidy up.
     *
     * @throws InvitationNotPendingException if the invitation was already closed or marked expired
     */
    public void cancel(Instant now, User cancelledBy) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(cancelledBy, "cancelledBy");
        requireStoredPending();
        this.status = InvitationStatus.CANCELLED;
        this.closedAt = now;
        this.cancelledBy = cancelledBy;
        this.updatedAt = now;
    }

    /**
     * Cancels the invitation on behalf of the system, for example because the person who sent it is no
     * longer allowed to invite. No user is recorded as the canceller ({@code cancelledBy} stays null): the
     * system is not a user and no other person is blamed. Everything else matches {@link #cancel}: it is
     * allowed while the stored status is still PENDING, even past the expiry time, and it sets the closed
     * and updated times to {@code now}.
     *
     * @throws InvitationNotPendingException if the invitation was already closed or marked expired
     */
    public void cancelBySystem(Instant now) {
        Objects.requireNonNull(now, "now");
        requireStoredPending();
        this.status = InvitationStatus.CANCELLED;
        this.closedAt = now;
        this.cancelledBy = null;
        this.updatedAt = now;
    }

    /**
     * Sends the invitation again and starts a fresh expiry period. Works on a live invitation and on one
     * that has passed its expiry while still stored PENDING (the renewed invitation keeps its role).
     *
     * @throws InvitationNotPendingException   if the invitation was already closed or marked expired
     * @throws InvitationResendTooSoonException if it was sent less than the resend interval ago
     */
    public void resend(Instant now) {
        Objects.requireNonNull(now, "now");
        requireStoredPending();
        Instant resendAllowedAt = lastSentAt.plus(TimingPolicy.INVITATION_RESEND_INTERVAL);
        if (now.isBefore(resendAllowedAt)) {
            throw new InvitationResendTooSoonException(
                    "Invitation was sent too recently to send again", Duration.between(now, resendAllowedAt));
        }
        this.lastSentAt = now;
        this.sendCount = sendCount + 1;
        this.expiresAt = now.plus(TimingPolicy.INVITATION_EXPIRY);
        this.updatedAt = now;
    }

    /**
     * Writes the EXPIRED marker for an invitation whose expiry has been reached, which frees the
     * one-pending-invitation slot. Correctness never depends on this being called.
     *
     * @throws IllegalStateException if the invitation is not a stored-PENDING one past its expiry
     */
    public void markExpired(Instant now) {
        Objects.requireNonNull(now, "now");
        if (effectiveStatus(now) != InvitationStatus.EXPIRED || status != InvitationStatus.PENDING) {
            throw new IllegalStateException("Only a pending invitation past its expiry can be marked expired");
        }
        this.status = InvitationStatus.EXPIRED;
        this.updatedAt = now;
    }

    private void requireLive(Instant now) {
        Objects.requireNonNull(now, "now");
        requireStoredPending();
        if (!now.isBefore(expiresAt)) {
            throw new InvitationExpiredException("Invitation has expired");
        }
    }

    private void requireStoredPending() {
        if (status != InvitationStatus.PENDING) {
            throw new InvitationNotPendingException("Invitation is not pending");
        }
    }

    /** True when the invitation was cancelled by the system, not by a user. */
    public boolean isCancelledBySystem() {
        return status == InvitationStatus.CANCELLED && cancelledBy == null;
    }

    // ----- getters ---------------------------------------------------------------------------------

    public UUID getId() { return id; }
    public Organization getOrganization() { return organization; }
    public User getInvitedUser() { return invitedUser; }
    public String getInvitedEmail() { return invitedEmail; }
    public OrganizationRole getRole() { return role; }
    /** The stored status. Use {@link #effectiveStatus(Instant)} to know the real status at a given time. */
    public InvitationStatus getStatus() { return status; }
    public User getInvitedBy() { return invitedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastSentAt() { return lastSentAt; }
    public int getSendCount() { return sendCount; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getClosedAt() { return closedAt; }
    public User getCancelledBy() { return cancelledBy; }
    public OrganizationMembership getMembership() { return membership; }
    public Instant getUpdatedAt() { return updatedAt; }
}
