package com.hotelmanagement.invitation;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Every lookup that serves a user or an organization takes that scope as an argument, so callers cannot
 * read an invitation without naming whose it is. Expiry is always decided by comparing the stored
 * expiry timestamp with a caller-supplied time, never by the stored status alone.
 */
public interface OrganizationInvitationRepository extends JpaRepository<OrganizationInvitation, UUID> {

    /** The invited user's own invitation, or empty (also when it belongs to someone else). */
    Optional<OrganizationInvitation> findByIdAndInvitedUserId(UUID id, UUID invitedUserId);

    /** An invitation of this organization, or empty (also when it belongs to another organization). */
    Optional<OrganizationInvitation> findByIdAndOrganizationId(UUID id, UUID organizationId);

    /** Loads the invitation with a row lock so accept, decline, cancel and resend run one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from OrganizationInvitation i where i.id = :id")
    Optional<OrganizationInvitation> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Loads an invitation of this organization with a row lock. Scoped by BOTH the invitation id and the
     * organization id, so an invitation of another organization is never returned (or locked), whatever id
     * the caller passes. Lock order for invitation work: the organization row first, then this invitation.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from OrganizationInvitation i where i.id = :id and i.organization.id = :organizationId")
    Optional<OrganizationInvitation> findByIdAndOrganizationIdForUpdate(
            @Param("id") UUID id, @Param("organizationId") UUID organizationId);

    /** The stored-PENDING invitation for this user in this organization, if any (it may be past expiry). */
    Optional<OrganizationInvitation> findByOrganizationIdAndInvitedUserIdAndStatus(
            UUID organizationId, UUID invitedUserId, InvitationStatus status);

    /** All invitations of an organization, newest first, for managers. Callers decide who may read this. */
    List<OrganizationInvitation> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

    List<OrganizationInvitation> findByInvitedUserIdAndStatusAndExpiresAtAfterOrderByCreatedAtDesc(
            UUID invitedUserId, InvitationStatus status, Instant expiresAfter);

    long countByOrganizationIdAndStatusAndExpiresAtAfter(
            UUID organizationId, InvitationStatus status, Instant expiresAfter);

    Optional<OrganizationInvitation> findFirstByOrganizationIdAndInvitedUserIdAndStatusOrderByClosedAtDesc(
            UUID organizationId, UUID invitedUserId, InvitationStatus status);

    /** The user's invitations that can still be accepted at {@code now}; expired ones are never returned. */
    default List<OrganizationInvitation> findLiveForInvitedUser(UUID invitedUserId, Instant now) {
        return findByInvitedUserIdAndStatusAndExpiresAtAfterOrderByCreatedAtDesc(
                invitedUserId, InvitationStatus.PENDING, now);
    }

    /** How many invitations of this organization can still be accepted at {@code now}. */
    default long countLive(UUID organizationId, Instant now) {
        return countByOrganizationIdAndStatusAndExpiresAtAfter(organizationId, InvitationStatus.PENDING, now);
    }

    /** The user's most recent declined invitation to this organization, used for the decline cooldown. */
    default Optional<OrganizationInvitation> findLatestDeclined(UUID organizationId, UUID invitedUserId) {
        return findFirstByOrganizationIdAndInvitedUserIdAndStatusOrderByClosedAtDesc(
                organizationId, invitedUserId, InvitationStatus.DECLINED);
    }
}
