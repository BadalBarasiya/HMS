package com.hotelmanagement.invitation;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditEventRepository;
import com.hotelmanagement.audit.AuditSubjectType;
import com.hotelmanagement.common.DatabaseTime;
import com.hotelmanagement.common.TimingPolicy;
import com.hotelmanagement.email.EmailMessage;
import com.hotelmanagement.email.EmailSender;
import com.hotelmanagement.organization.MembershipStatus;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationAccessService;
import com.hotelmanagement.organization.OrganizationMembership;
import com.hotelmanagement.organization.OrganizationMembershipRepository;
import com.hotelmanagement.organization.OrganizationRepository;
import com.hotelmanagement.organization.OrganizationRole;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Organization invitations, as seen by the organization's owners and admins, and by the invited user's inbox,
 * including the invited user's decisions to accept or decline (see the section on accept and decline below).
 *
 * <p><b>Who may do what.</b> Only an ACTIVE owner or admin of the organization may create, list, view, resend or
 * cancel its invitations (404 if they have no ACTIVE membership there, 403 for a plain member). An owner may
 * invite any role; an admin only ORGANIZATION_MEMBER, and an admin may only resend or cancel invitations for that
 * role. Creating, resending and cancelling also need a verified email address. The actor always comes from the
 * security principal and the organization from the URL; nothing else is trusted.
 *
 * <p><b>Locking.</b> Every change takes the ORGANIZATION row lock first and the invitation row lock second (the
 * same order the accept flow will use), so two changes in one organization take turns and cannot deadlock. This is
 * what makes the 50-live-invitations limit and the one-pending-invitation rule safe: they are checked while the
 * organization lock is held. The database's partial unique index is only the last line of defense.
 *
 * <p><b>Time.</b> {@link DatabaseTime#now()} is read AFTER the locks are held, never before, so waiting for a lock
 * cannot leave a stale timestamp behind. Expiry is decided by comparing {@code expires_at} with that time.
 *
 * <p><b>Email.</b> The invitation is committed first; the notification is sent afterwards, outside any
 * transaction, and is best effort. If sending fails the invitation stays and the outcome says
 * {@code notificationSent=false}. A failed notification still counts as a send for the one-hour resend interval.
 * Invitations carry no secret and the email contains no link that grants anything: the invited user signs in and
 * accepts there.
 *
 * <p><b>Audit.</b> Events carry ids, the role and counters only: never an email address or a token.
 */
@Service
public class InvitationService {

    private static final Logger log = LoggerFactory.getLogger(InvitationService.class);
    private static final String ONE_PENDING_INDEX = "organization_invitations_one_pending_idx";

    private final OrganizationRepository organizations;
    private final OrganizationMembershipRepository memberships;
    private final OrganizationInvitationRepository invitations;
    private final UserRepository users;
    private final AuditEventRepository audits;
    private final OrganizationAccessService access;
    private final EmailSender emailSender;
    private final DatabaseTime databaseTime;
    private final String frontendBaseUrl;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;

    public InvitationService(
            OrganizationRepository organizations,
            OrganizationMembershipRepository memberships,
            OrganizationInvitationRepository invitations,
            UserRepository users,
            AuditEventRepository audits,
            OrganizationAccessService access,
            EmailSender emailSender,
            DatabaseTime databaseTime,
            PlatformTransactionManager transactionManager,
            @Value("${app.frontend-base-url:http://localhost:5173}") String frontendBaseUrl) {
        this.organizations = organizations;
        this.memberships = memberships;
        this.invitations = invitations;
        this.users = users;
        this.audits = audits;
        this.access = access;
        this.emailSender = emailSender;
        this.databaseTime = databaseTime;
        this.frontendBaseUrl = frontendBaseUrl.endsWith("/")
                ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1)
                : frontendBaseUrl;
        this.tx = new TransactionTemplate(transactionManager);
        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
    }

    /** What a changing transaction hands to the (post-commit) email step. */
    private record Prepared(InvitationView view, String toEmail, String inviteeName, String inviterName) {}

    /**
     * The outcome of a decision transaction. A failure that must be reported to the caller AFTER something was
     * committed (an expiry marker, a system cancellation) is carried here and thrown once the transaction is over;
     * throwing it inside would roll the committed state back.
     */
    private record Decision(InvitationDecisionView view, RuntimeException failure) {
        static Decision succeeded(InvitationDecisionView view) {
            return new Decision(view, null);
        }

        static Decision committedThenFailed(RuntimeException failure) {
            return new Decision(null, failure);
        }

        InvitationDecisionView resolve() {
            if (failure != null) {
                throw failure;
            }
            return view;
        }
    }

    /** The authorized actor, with the organization row that is now locked. */
    private record Actor(User user, OrganizationMembership membership, Organization organization) {}

    // ------------------------------------------------------------------------------------------------ create

    /**
     * Invites an existing, active, verified user to the organization.
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 (no ACTIVE membership, or no such user),
     *         403 (role not allowed)
     * @throws com.hotelmanagement.auth.verification.EmailNotVerifiedException the actor's email is not verified
     * @throws AlreadyMemberException the user already has a non-inactive membership here
     * @throws InvitationAlreadyPendingException the user already has a live invitation here
     * @throws DeclineCooldownException the user declined this organization less than an hour ago
     * @throws InvitationLimitReachedException the organization already has 50 live invitations
     */
    public InvitationOutcome create(UUID actorId, UUID organizationId, String inviteeEmail, OrganizationRole role) {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(organizationId, "organizationId");
        Objects.requireNonNull(inviteeEmail, "inviteeEmail");
        Objects.requireNonNull(role, "role");
        rejectNonManagersWithoutLocking(actorId, organizationId);

        Prepared prepared;
        try {
            prepared = tx.execute(status -> createLocked(actorId, organizationId, normalize(inviteeEmail), role));
        } catch (DataIntegrityViolationException failure) {
            // Cannot happen while the organization lock is honored; if some other writer got in, say what it means.
            if (violatesOnePendingRule(failure)) {
                throw new InvitationAlreadyPendingException("This user already has a pending invitation");
            }
            throw failure;
        }
        return new InvitationOutcome(prepared.view(), notifyInvitee(prepared));
    }

    private Prepared createLocked(UUID actorId, UUID organizationId, String email, OrganizationRole role) {
        Actor actor = lockAndAuthorizeForChange(actorId, organizationId);
        access.requireCanAssign(actor.membership(), role);

        Instant now = databaseTime.now();            // after the organization lock
        User invitee = findInvitableUser(email);
        requireNoBlockingMembership(actor, invitee, organizationId);

        Optional<OrganizationInvitation> pending = invitations.findByOrganizationIdAndInvitedUserIdAndStatus(
                organizationId, invitee.getId(), InvitationStatus.PENDING);
        if (pending.isPresent()) {
            OrganizationInvitation old = pending.get();
            if (old.isLive(now)) {
                throw new InvitationAlreadyPendingException("This user already has a pending invitation");
            }
            // Stored PENDING but past its expiry: close it so the unique pending slot is free again.
            old.markExpired(now);
            invitations.saveAndFlush(old);
            audits.save(AuditEvent.of(now, null, AuditAction.INVITATION_EXPIRED, organizationId,
                    AuditSubjectType.INVITATION, old.getId(), Map.of("initiator", "SYSTEM")));
        }

        invitations.findLatestDeclined(organizationId, invitee.getId()).ifPresent(declined -> {
            Instant allowedAt = declined.getClosedAt().plus(TimingPolicy.DECLINE_COOLDOWN);
            if (now.isBefore(allowedAt)) {
                throw new DeclineCooldownException(
                        "This user declined an invitation recently. Try again later.", Duration.between(now, allowedAt));
            }
        });

        requireRoomForAnotherLiveInvitation(organizationId, now);

        OrganizationInvitation invitation = invitations.saveAndFlush(
                OrganizationInvitation.create(actor.organization(), invitee, role, actor.user(), now));
        audits.save(AuditEvent.of(now, actorId, AuditAction.INVITATION_CREATED, organizationId,
                AuditSubjectType.INVITATION, invitation.getId(), Map.of("role", role.name())));
        return prepared(invitation, now);
    }

    // ------------------------------------------------------------------------------------------------ resend

    /**
     * Sends an invitation again and starts a new 7-day expiry. Allowed for a stored-PENDING invitation, including
     * one past its expiry (that revives it, so the 50-invitation limit is checked again). At most once an hour.
     */
    public InvitationOutcome resend(UUID actorId, UUID organizationId, UUID invitationId) {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(organizationId, "organizationId");
        Objects.requireNonNull(invitationId, "invitationId");
        rejectNonManagersWithoutLocking(actorId, organizationId);

        Prepared prepared = tx.execute(status -> resendLocked(actorId, organizationId, invitationId));
        return new InvitationOutcome(prepared.view(), notifyInvitee(prepared));
    }

    private Prepared resendLocked(UUID actorId, UUID organizationId, UUID invitationId) {
        Actor actor = lockAndAuthorizeForChange(actorId, organizationId);
        OrganizationInvitation invitation = invitations.findByIdAndOrganizationIdForUpdate(invitationId, organizationId)
                .orElseThrow(InvitationService::invitationNotFound);
        access.requireCanAssign(actor.membership(), invitation.getRole());

        Instant now = databaseTime.now();            // after both locks
        if (invitation.getStatus() != InvitationStatus.PENDING) {
            throw new InvitationNotPendingException("Only a pending invitation can be sent again");
        }
        User invitee = invitation.getInvitedUser();
        if (!invitee.isActive()) {
            throw invitableUserNotFound();
        }
        requireNoBlockingMembership(actor, invitee, organizationId);
        if (!invitation.isLive(now)) {
            // Past its expiry but never closed: sending it again makes it live again, so it needs room.
            requireRoomForAnotherLiveInvitation(organizationId, now);
        }

        invitation.resend(now);                      // enforces the one-hour interval
        invitations.saveAndFlush(invitation);
        audits.save(AuditEvent.of(now, actorId, AuditAction.INVITATION_RESENT, organizationId,
                AuditSubjectType.INVITATION, invitation.getId(), Map.of("sendCount", invitation.getSendCount())));
        return prepared(invitation, now);
    }

    // ------------------------------------------------------------------------------------------------ cancel

    /**
     * Cancels an invitation on behalf of the acting user, who is recorded as the canceller. Allowed for a
     * stored-PENDING invitation, including one past its expiry.
     */
    public InvitationView cancel(UUID actorId, UUID organizationId, UUID invitationId) {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(organizationId, "organizationId");
        Objects.requireNonNull(invitationId, "invitationId");
        rejectNonManagersWithoutLocking(actorId, organizationId);

        return tx.execute(status -> {
            Actor actor = lockAndAuthorizeForChange(actorId, organizationId);
            OrganizationInvitation invitation = invitations.findByIdAndOrganizationIdForUpdate(invitationId, organizationId)
                    .orElseThrow(InvitationService::invitationNotFound);
            access.requireCanAssign(actor.membership(), invitation.getRole());

            Instant now = databaseTime.now();        // after both locks
            if (invitation.getStatus() != InvitationStatus.PENDING) {
                throw new InvitationNotPendingException("Only a pending invitation can be cancelled");
            }
            invitation.cancel(now, actor.user());
            invitations.saveAndFlush(invitation);
            audits.save(AuditEvent.of(now, actorId, AuditAction.INVITATION_CANCELLED, organizationId,
                    AuditSubjectType.INVITATION, invitation.getId(), Map.of("initiator", "USER")));
            return InvitationView.from(invitation, now);
        });
    }

    // ------------------------------------------------------------------------------------------------ reads

    /** An organization's invitations, newest first, optionally only those whose EFFECTIVE status matches. */
    public List<InvitationView> list(UUID actorId, UUID organizationId, InvitationStatus onlyStatus) {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(organizationId, "organizationId");
        return readTx.execute(status -> {
            access.requireMembershipManager(actorId, organizationId);
            Instant now = databaseTime.now();
            return invitations.findByOrganizationIdOrderByCreatedAtDesc(organizationId).stream()
                    .map(invitation -> InvitationView.from(invitation, now))
                    .filter(view -> onlyStatus == null || view.status() == onlyStatus)
                    .toList();
        });
    }

    /** One invitation of this organization. An id from another organization is simply "not found". */
    public InvitationView get(UUID actorId, UUID organizationId, UUID invitationId) {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(organizationId, "organizationId");
        Objects.requireNonNull(invitationId, "invitationId");
        return readTx.execute(status -> {
            access.requireMembershipManager(actorId, organizationId);
            OrganizationInvitation invitation = invitations.findByIdAndOrganizationId(invitationId, organizationId)
                    .orElseThrow(InvitationService::invitationNotFound);
            return InvitationView.from(invitation, databaseTime.now());
        });
    }

    /** The authenticated user's own invitations that can still be accepted (pending and not expired). */
    public List<ReceivedInvitationView> listReceived(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return readTx.execute(status -> invitations.findLiveForInvitedUser(userId, databaseTime.now()).stream()
                .map(ReceivedInvitationView::from)
                .toList());
    }

    // ------------------------------------------------------------------------------------------ accept / decline

    /**
     * The invited user accepts their own invitation: an ACTIVE membership is created, or an INACTIVE one is
     * reactivated with the invited role. Only the signed-in user's id is used; the invitation id is the only other
     * input, and an invitation that is not theirs is simply "not found".
     *
     * <p>Lock order: organization row, then the invitation row (scoped to that organization); the user, the
     * inviter and the memberships are read after both locks, and {@link DatabaseTime#now()} after that. The
     * organization id is learned first from a scalar query that loads and locks nothing.
     *
     * <p>Two outcomes are COMMITTED before their exception is thrown: an invitation past its expiry is marked
     * EXPIRED (410), and an invitation whose inviter may no longer invite, or may no longer manage the invitee's
     * inactive membership, is cancelled by the system (409 INVITER_NO_LONGER_AUTHORIZED); likewise an invitation
     * for a user who is meanwhile already a member is cancelled by the system (409 ALREADY_MEMBER).
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 (not the user's invitation, or the
     *         invitation's email no longer matches the user's)
     * @throws com.hotelmanagement.auth.verification.EmailNotVerifiedException the user's email is not verified
     * @throws InvitationExpiredException the invitation has expired (it is now marked EXPIRED)
     * @throws InvitationNotPendingException already accepted, declined or cancelled
     * @throws InviterNoLongerAuthorizedException see above (the invitation is now CANCELLED by the system)
     * @throws AlreadyMemberException the user already has an ACTIVE (or legacy INVITED) membership
     * @throws MembershipSuspendedException the user's membership is SUSPENDED (nothing is changed)
     */
    public InvitationDecisionView accept(UUID userId, UUID invitationId) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(invitationId, "invitationId");
        UUID organizationId = locateOwnInvitation(userId, invitationId, true);
        return tx.execute(status -> acceptLocked(userId, organizationId, invitationId)).resolve();
    }

    /**
     * The invited user declines their own invitation. A verified email is NOT required (declining only closes
     * their own invitation). Same lock order, time rule and error answers as {@link #accept} for ownership,
     * expiry and closed invitations. Declining starts the one-hour decline cooldown for new invitations.
     */
    public InvitationDecisionView decline(UUID userId, UUID invitationId) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(invitationId, "invitationId");
        UUID organizationId = locateOwnInvitation(userId, invitationId, false);
        return tx.execute(status -> declineLocked(userId, organizationId, invitationId)).resolve();
    }

    /**
     * A cheap refusal in its own short transaction, BEFORE any lock: finds the organization of the user's OWN
     * invitation (404 for any other id, so existence is never revealed) and checks the user. Loads no invitation
     * entity. The decisions that count are taken again under the locks.
     */
    private UUID locateOwnInvitation(UUID userId, UUID invitationId, boolean requireVerifiedEmail) {
        return readTx.execute(status -> {
            UUID organizationId = invitations.findOrganizationIdByIdAndInvitedUserId(invitationId, userId)
                    .orElseThrow(InvitationService::invitationNotFound);
            User user = users.findById(userId).filter(User::isActive)
                    .orElseThrow(InvitationService::invitationNotFound);
            if (requireVerifiedEmail) {
                access.requireVerifiedEmail(user);
            }
            return organizationId;
        });
    }

    private Decision acceptLocked(UUID userId, UUID organizationId, UUID invitationId) {
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(InvitationService::invitationNotFound);
        OrganizationInvitation invitation = invitations.findByIdAndOrganizationIdForUpdate(invitationId, organizationId)
                .orElseThrow(InvitationService::invitationNotFound);
        User user = requireInvitee(invitation, userId);
        access.requireVerifiedEmail(user);

        Instant now = databaseTime.now();            // after both locks
        Decision closed = refuseUnlessPending(invitation, now, organizationId);
        if (closed != null) {
            return closed;
        }

        OrganizationMembership inviterMembership = findAuthorizedInviterMembership(invitation, organizationId);
        if (inviterMembership == null) {
            return cancelBySystemThenFail(invitation, now, organizationId, "INVITER_NOT_AUTHORIZED",
                    new InviterNoLongerAuthorizedException("The inviter may no longer invite"));
        }

        Optional<OrganizationMembership> existing = memberships.findByUserIdAndOrganizationId(userId, organizationId);
        boolean reactivated = false;
        OrganizationMembership membership;
        if (existing.isEmpty()) {
            membership = createMembership(user, organization, invitation.getRole());
            audits.save(AuditEvent.of(now, userId, AuditAction.MEMBERSHIP_CREATED, organizationId,
                    AuditSubjectType.MEMBERSHIP, membership.getId(),
                    Map.of("role", invitation.getRole().name(), "source", "INVITATION")));
        } else {
            membership = existing.get();
            switch (membership.getStatus()) {
                case ACTIVE, INVITED -> {
                    return cancelBySystemThenFail(invitation, now, organizationId, "ALREADY_MEMBER",
                            new AlreadyMemberException("The user is already a member of the organization"));
                }
                case SUSPENDED -> throw new MembershipSuspendedException("The membership is suspended");
                case INACTIVE -> {
                    if (!OrganizationAccessService.mayManage(inviterMembership.getRole(), membership.getRole())) {
                        return cancelBySystemThenFail(invitation, now, organizationId, "INVITER_CANNOT_MANAGE_MEMBERSHIP",
                                new InviterNoLongerAuthorizedException("The inviter may not manage this membership"));
                    }
                    membership.changeRole(invitation.getRole());
                    membership.changeStatus(MembershipStatus.ACTIVE);
                    memberships.saveAndFlush(membership);
                    reactivated = true;
                    audits.save(AuditEvent.of(now, userId, AuditAction.MEMBERSHIP_REACTIVATED, organizationId,
                            AuditSubjectType.MEMBERSHIP, membership.getId(),
                            Map.of("role", invitation.getRole().name(), "source", "INVITATION")));
                }
            }
        }

        invitation.accept(now, membership);
        invitations.saveAndFlush(invitation);
        audits.save(AuditEvent.of(now, userId, AuditAction.INVITATION_ACCEPTED, organizationId,
                AuditSubjectType.INVITATION, invitation.getId(),
                Map.of("role", invitation.getRole().name(), "membershipId", membership.getId().toString(),
                        "reactivated", reactivated)));
        return Decision.succeeded(InvitationDecisionView.accepted(invitation, membership, reactivated));
    }

    private Decision declineLocked(UUID userId, UUID organizationId, UUID invitationId) {
        organizations.findByIdForUpdate(organizationId).orElseThrow(InvitationService::invitationNotFound);
        OrganizationInvitation invitation = invitations.findByIdAndOrganizationIdForUpdate(invitationId, organizationId)
                .orElseThrow(InvitationService::invitationNotFound);
        requireInvitee(invitation, userId);

        Instant now = databaseTime.now();            // after both locks
        Decision closed = refuseUnlessPending(invitation, now, organizationId);
        if (closed != null) {
            return closed;
        }

        invitation.decline(now);
        invitations.saveAndFlush(invitation);
        audits.save(AuditEvent.of(now, userId, AuditAction.INVITATION_DECLINED, organizationId,
                AuditSubjectType.INVITATION, invitation.getId(), Map.of("role", invitation.getRole().name())));
        return Decision.succeeded(InvitationDecisionView.declined(invitation));
    }

    /**
     * Under the locks: the invitation must be this user's, the user must still be active, and the invitation's email
     * must still be the user's current address. Anything else is "not found", changes nothing and says nothing
     * about the invitation.
     */
    private User requireInvitee(OrganizationInvitation invitation, UUID userId) {
        if (!invitation.getInvitedUser().getId().equals(userId)) {
            throw invitationNotFound();
        }
        User user = users.findById(userId).filter(User::isActive).orElseThrow(InvitationService::invitationNotFound);
        if (!normalize(user.getEmail()).equals(invitation.getInvitedEmail())) {
            throw invitationNotFound();
        }
        return user;
    }

    /**
     * Null if the invitation is live. Otherwise the answer to give: an invitation past its expiry is marked EXPIRED
     * now (committed) and reported as 410; one that is already closed is reported as 409 without any change.
     */
    private Decision refuseUnlessPending(OrganizationInvitation invitation, Instant now, UUID organizationId) {
        InvitationStatus effective = invitation.effectiveStatus(now);
        if (effective == InvitationStatus.PENDING) {
            return null;
        }
        if (effective == InvitationStatus.EXPIRED) {
            if (invitation.getStatus() == InvitationStatus.PENDING) {
                invitation.markExpired(now);
                invitations.saveAndFlush(invitation);
                audits.save(AuditEvent.of(now, null, AuditAction.INVITATION_EXPIRED, organizationId,
                        AuditSubjectType.INVITATION, invitation.getId(), Map.of("initiator", "SYSTEM")));
            }
            return Decision.committedThenFailed(new InvitationExpiredException("Invitation has expired"));
        }
        throw new InvitationNotPendingException("Invitation is not pending");
    }

    /**
     * The inviter's ACTIVE membership if they are still an active, verified user who may assign this invitation's
     * role; otherwise null. Read after the organization lock, so it cannot change while we look at it.
     */
    private OrganizationMembership findAuthorizedInviterMembership(OrganizationInvitation invitation, UUID organizationId) {
        User inviter = users.findById(invitation.getInvitedBy().getId()).orElse(null);
        if (inviter == null || !inviter.isActive() || !inviter.isEmailVerified()) {
            return null;
        }
        return memberships.findByUserIdAndOrganizationId(inviter.getId(), organizationId)
                .filter(found -> found.getStatus() == MembershipStatus.ACTIVE)
                .filter(found -> OrganizationAccessService.mayAssign(found.getRole(), invitation.getRole()))
                .orElse(null);
    }

    private Decision cancelBySystemThenFail(
            OrganizationInvitation invitation, Instant now, UUID organizationId, String reason, RuntimeException failure) {
        invitation.cancelBySystem(now);
        invitations.saveAndFlush(invitation);
        audits.save(AuditEvent.of(now, null, AuditAction.INVITATION_CANCELLED, organizationId,
                AuditSubjectType.INVITATION, invitation.getId(), Map.of("initiator", "SYSTEM", "reason", reason)));
        return Decision.committedThenFailed(failure);
    }

    private OrganizationMembership createMembership(User user, Organization organization, OrganizationRole role) {
        try {
            return memberships.saveAndFlush(new OrganizationMembership(user, organization, role, MembershipStatus.ACTIVE));
        } catch (DataIntegrityViolationException failure) {
            // Cannot happen while the organization lock is honored; the unique constraint is the last line of defense.
            throw new AlreadyMemberException("The user is already a member of the organization");
        }
    }

    // ------------------------------------------------------------------------------------------------ shared rules

    /**
     * A cheap refusal in its own short transaction, BEFORE any lock is taken: someone who is not an owner or admin
     * of this organization must not be able to make the application lock its row. The decision that counts is
     * taken again, under the lock, in {@link #lockAndAuthorizeForChange}.
     */
    private void rejectNonManagersWithoutLocking(UUID actorId, UUID organizationId) {
        readTx.executeWithoutResult(status -> access.requireMembershipManager(actorId, organizationId));
    }

    /**
     * Locks the organization row, THEN reads the actor's membership and user (so both are fresh, and cannot
     * change while the lock is held, because membership changes take the same lock). Requires an ACTIVE owner or
     * admin, an active user and a verified email address.
     */
    private Actor lockAndAuthorizeForChange(UUID actorId, UUID organizationId) {
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));
        OrganizationMembership membership = access.requireMembershipManager(actorId, organizationId);
        User user = users.findById(actorId)
                .filter(User::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));
        access.requireVerifiedEmail(user);
        return new Actor(user, membership, organization);
    }

    /**
     * Unknown, deactivated and unverified accounts are indistinguishable: one answer, so the endpoint cannot be
     * used to find out which addresses are registered or in what state.
     */
    private User findInvitableUser(String normalizedEmail) {
        return users.findByEmail(normalizedEmail)
                .filter(user -> user.isActive() && user.isEmailVerified())
                .orElseThrow(InvitationService::invitableUserNotFound);
    }

    /**
     * A user who is already a member (ACTIVE, SUSPENDED or the legacy INVITED state) cannot be invited: suspended
     * memberships are not changed by ordinary organization workflows. An INACTIVE membership may be invited again
     * (acceptance will reactivate it), but only by someone allowed to manage it, so an admin cannot use an
     * invitation to change an inactive owner's or admin's membership.
     */
    private void requireNoBlockingMembership(Actor actor, User invitee, UUID organizationId) {
        Optional<OrganizationMembership> existing =
                memberships.findByUserIdAndOrganizationId(invitee.getId(), organizationId);
        if (existing.isEmpty()) {
            return;
        }
        if (existing.get().getStatus() != MembershipStatus.INACTIVE) {
            throw new AlreadyMemberException("This user is already a member of the organization");
        }
        access.requireCanManage(actor.membership(), existing.get());
    }

    private void requireRoomForAnotherLiveInvitation(UUID organizationId, Instant now) {
        if (invitations.countLive(organizationId, now) >= TimingPolicy.MAX_PENDING_INVITATIONS_PER_ORGANIZATION) {
            throw new InvitationLimitReachedException("This organization already has the maximum number of pending invitations");
        }
    }

    private Prepared prepared(OrganizationInvitation invitation, Instant now) {
        return new Prepared(
                InvitationView.from(invitation, now),
                invitation.getInvitedEmail(),
                invitation.getInvitedUser().getName(),
                invitation.getInvitedBy().getName());
    }

    // ------------------------------------------------------------------------------------------------ email

    /** Best effort, outside every transaction. Never throws; never logs the address. */
    private boolean notifyInvitee(Prepared prepared) {
        try {
            emailSender.send(new EmailMessage(prepared.toEmail(), "You have been invited to an organization on Stayline",
                    body(prepared)));
            return true;
        } catch (RuntimeException failure) {
            log.warn("Could not send the invitation email: {}", failure.getClass().getSimpleName());
            return false;
        }
    }

    private String body(Prepared prepared) {
        InvitationView view = prepared.view();
        return "Hello " + prepared.inviteeName() + ",\n\n"
                + prepared.inviterName() + " has invited you to join " + view.organizationName()
                + " on Stayline as " + view.role().name().replace("ORGANIZATION_", "").toLowerCase(Locale.ROOT) + ".\n\n"
                + "Sign in and open your invitations to accept or decline:\n"
                + frontendBaseUrl + "/invitations\n\n"
                + "The invitation expires on " + view.expiresAt() + ".\n"
                + "If you were not expecting it, you can ignore this email.\n";
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean violatesOnePendingRule(DataIntegrityViolationException failure) {
        String message = failure.getMostSpecificCause().getMessage();
        return message != null && message.contains(ONE_PENDING_INDEX);
    }

    private static ResponseStatusException invitationNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation not found");
    }

    private static ResponseStatusException invitableUserNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No user can be invited with that email address");
    }
}
