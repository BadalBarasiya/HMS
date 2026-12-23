package com.hotelmanagement.organization;

import com.hotelmanagement.auth.verification.EmailNotVerifiedException;
import com.hotelmanagement.user.User;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Decides whether the authenticated user may act inside an organization. This is the one place for the
 * organization-level permission rules; membership management and invitations both use it.
 *
 * <p>The user id always comes from the Spring Security principal and the organization id from the URL;
 * nothing the frontend sends in a body is trusted. Access is always looked up as the pair
 * (user, organization), so a role in one organization never carries over to another.
 *
 * <ul>
 *   <li>No ACTIVE membership (never a member, INACTIVE, INVITED or SUSPENDED): 404, so the existence
 *       of other organizations is not revealed.</li>
 *   <li>ACTIVE membership with a role that is not allowed for the action: 403.</li>
 * </ul>
 *
 * <p>Role rules: only owners and admins manage memberships, invitations and hotels. An owner may assign
 * and manage every role; an admin may assign and manage only ORGANIZATION_MEMBER. A plain member may do
 * none of this. There is no separate "manager" organization role.
 *
 * <p>Organization membership never grants hotel access by itself: managing hotels requires the owner
 * or admin role. Plain members get no hotel access until hotel memberships exist.
 */
@Service
@Transactional(readOnly = true)
public class OrganizationAccessService {

    private static final Set<OrganizationRole> ANY_ROLE = EnumSet.allOf(OrganizationRole.class);
    private static final Set<OrganizationRole> OWNER_ONLY = EnumSet.of(OrganizationRole.ORGANIZATION_OWNER);
    private static final Set<OrganizationRole> OWNER_OR_ADMIN =
            EnumSet.of(OrganizationRole.ORGANIZATION_OWNER, OrganizationRole.ORGANIZATION_ADMIN);

    private final OrganizationMembershipRepository memberships;

    public OrganizationAccessService(OrganizationMembershipRepository memberships) {
        this.memberships = memberships;
    }

    // ----- who may act in an organization ----------------------------------------------------------------

    /** Only an owner may do this (renaming the organization). */
    public OrganizationMembership requireOwner(UUID actorId, UUID organizationId) {
        return requireActiveMember(actorId, organizationId, OWNER_ONLY);
    }

    /** An owner or an admin may do this (everything about the organization's hotels). */
    public OrganizationMembership requireHotelManager(UUID actorId, UUID organizationId) {
        return requireActiveMember(actorId, organizationId, OWNER_OR_ADMIN);
    }

    /** An owner or an admin may do this (managing memberships and invitations). */
    public OrganizationMembership requireMembershipManager(UUID actorId, UUID organizationId) {
        return requireActiveMember(actorId, organizationId, OWNER_OR_ADMIN);
    }

    /** Any ACTIVE member, in any role (for example reading the membership list). */
    public OrganizationMembership requireAnyActiveMember(UUID actorId, UUID organizationId) {
        return requireActiveMember(actorId, organizationId, ANY_ROLE);
    }

    /**
     * Returns the actor's membership in this organization if it is ACTIVE and its role is in
     * {@code allowedRoles}; otherwise 404 (no ACTIVE membership) or 403 (role not allowed).
     */
    public OrganizationMembership requireActiveMember(
            UUID actorId, UUID organizationId, Set<OrganizationRole> allowedRoles) {
        OrganizationMembership membership = memberships.findByUserIdAndOrganizationId(actorId, organizationId)
                .filter(found -> found.getStatus() == MembershipStatus.ACTIVE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));

        if (!allowedRoles.contains(membership.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Your organization role does not allow this action");
        }
        return membership;
    }

    // ----- which roles an actor may assign or manage ------------------------------------------------------

    /**
     * True if someone with {@code actorRole} may give {@code target} to another user (by adding or
     * inviting them, or changing their role). Owners: every role. Admins: only ORGANIZATION_MEMBER.
     * Plain members: nothing. Pure and stateless, so it can also re-check an inviter later.
     */
    public static boolean mayAssign(OrganizationRole actorRole, OrganizationRole target) {
        Objects.requireNonNull(actorRole, "actorRole");
        Objects.requireNonNull(target, "target");
        return switch (actorRole) {
            case ORGANIZATION_OWNER -> true;
            case ORGANIZATION_ADMIN -> target == OrganizationRole.ORGANIZATION_MEMBER;
            case ORGANIZATION_MEMBER -> false;
        };
    }

    /**
     * True if someone with {@code actorRole} may manage (change, deactivate, remove) a membership whose
     * current role is {@code targetRole}. Owners: any. Admins: only plain members. Plain members: none.
     */
    public static boolean mayManage(OrganizationRole actorRole, OrganizationRole targetRole) {
        Objects.requireNonNull(actorRole, "actorRole");
        Objects.requireNonNull(targetRole, "targetRole");
        return switch (actorRole) {
            case ORGANIZATION_OWNER -> true;
            case ORGANIZATION_ADMIN -> targetRole == OrganizationRole.ORGANIZATION_MEMBER;
            case ORGANIZATION_MEMBER -> false;
        };
    }

    /** 403 unless the actor may assign {@code role}. */
    public void requireCanAssign(OrganizationMembership actor, OrganizationRole role) {
        if (!mayAssign(actor.getRole(), role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Organization admins can only assign the member role");
        }
    }

    /** 403 unless the actor may manage the target membership. */
    public void requireCanManage(OrganizationMembership actor, OrganizationMembership target) {
        if (!mayManage(actor.getRole(), target.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Organization admins can only manage members");
        }
    }

    // ----- the actor's own account ----------------------------------------------------------------------------

    /**
     * An unverified user may not invite or manage others. Pass a User that was just read from the database,
     * not one carried from earlier in the request. Throws EmailNotVerifiedException (403 EMAIL_NOT_VERIFIED).
     */
    public void requireVerifiedEmail(User actor) {
        Objects.requireNonNull(actor, "actor");
        if (!actor.isEmailVerified()) {
            throw new EmailNotVerifiedException();
        }
    }
}
