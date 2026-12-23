package com.hotelmanagement.organization;

import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Organization membership management.
 *
 * <p>Every method receives the acting user's id from the authenticated principal and the organization
 * id from the URL path. Nothing else is trusted for tenant scoping: each membership is looked up by
 * both its id and its organization id.
 *
 * <p>Rules:
 * <ul>
 *   <li>Non-members and inactive members get 404, so existence of other organizations is not revealed.</li>
 *   <li>Any active member may read the membership list and see every member's name. Only owners and admins
 *       see email addresses; for plain members {@code email} is null. The viewer's role always comes from
 *       their own ACTIVE membership in the requested organization, never from the request.</li>
 *   <li>Owners may manage any membership and assign any role.</li>
 *   <li>Admins may manage and assign only ORGANIZATION_MEMBER memberships.</li>
 *   <li>These role rules are implemented once, in {@link OrganizationAccessService}.</li>
 *   <li>An organization must always keep at least one ACTIVE ORGANIZATION_OWNER.</li>
 *   <li>SUSPENDED is reserved for platform administration: organization owners and admins cannot set it,
 *       and cannot change, reactivate or remove a SUSPENDED membership.</li>
 * </ul>
 *
 * <p>Mutating methods lock the organization row first, so concurrent changes to one organization are
 * serialized and the last-owner check cannot be raced.
 */
@Service
@Transactional
public class OrganizationMembershipService {

    private final OrganizationRepository organizations;
    private final OrganizationMembershipRepository memberships;
    private final UserRepository users;
    private final OrganizationAccessService access;

    public OrganizationMembershipService(
            OrganizationRepository organizations,
            OrganizationMembershipRepository memberships,
            UserRepository users,
            OrganizationAccessService access) {
        this.organizations = organizations;
        this.memberships = memberships;
        this.users = users;
        this.access = access;
    }

    /** Creates an organization and makes the creator its ACTIVE ORGANIZATION_OWNER. */
    public OrganizationView createOrganization(UUID actorId, String name) {
        User creator = users.findById(actorId).orElseThrow(() -> notFound("User not found"));
        Organization organization = organizations.save(new Organization(name.trim()));
        memberships.save(new OrganizationMembership(
                creator, organization, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE));
        return OrganizationView.from(organization);
    }

    public List<OrganizationMembershipView> list(UUID actorId, UUID organizationId) {
        boolean includeEmail = OrganizationMembershipView.mayViewEmails(
                access.requireAnyActiveMember(actorId, organizationId).getRole());
        return memberships.findByOrganizationIdOrderByCreatedAtAsc(organizationId).stream()
                .map(membership -> OrganizationMembershipView.from(membership, includeEmail))
                .toList();
    }

    public OrganizationMembershipView get(UUID actorId, UUID organizationId, UUID membershipId) {
        boolean includeEmail = OrganizationMembershipView.mayViewEmails(
                access.requireAnyActiveMember(actorId, organizationId).getRole());
        return OrganizationMembershipView.from(requireMembership(organizationId, membershipId), includeEmail);
    }

    public OrganizationMembershipView add(UUID actorId, UUID organizationId, String email, OrganizationRole role) {
        Organization organization = lockOrganization(organizationId);
        OrganizationMembership actor = access.requireMembershipManager(actorId, organizationId);
        access.requireCanAssign(actor, role);

        User target = users.findByEmail(normalizeEmail(email))
                .filter(User::isActive)
                .orElseThrow(() -> notFound("User not found"));

        if (memberships.findByUserIdAndOrganizationId(target.getId(), organizationId).isPresent()) {
            throw duplicateMembership();
        }

        try {
            OrganizationMembership saved = memberships.saveAndFlush(
                    new OrganizationMembership(target, organization, role, MembershipStatus.ACTIVE));
            return OrganizationMembershipView.from(saved, OrganizationMembershipView.mayViewEmails(actor.getRole()));
        } catch (DataIntegrityViolationException exception) {
            // A concurrent insert can slip past the check above; the unique constraint is the final guard.
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "User is already a member of this organization", exception);
        }
    }

    public OrganizationMembershipView changeRole(
            UUID actorId, UUID organizationId, UUID membershipId, OrganizationRole newRole) {
        lockOrganization(organizationId);
        OrganizationMembership actor = access.requireMembershipManager(actorId, organizationId);
        OrganizationMembership target = requireMembership(organizationId, membershipId);

        access.requireCanManage(actor, target);
        requireNotSuspended(target);
        access.requireCanAssign(actor, newRole);

        if (isActiveOwner(target) && newRole != OrganizationRole.ORGANIZATION_OWNER) {
            requireAnotherActiveOwner(organizationId);
        }

        target.changeRole(newRole);
        return OrganizationMembershipView.from(target, OrganizationMembershipView.mayViewEmails(actor.getRole()));
    }

    /** Only ACTIVE and INACTIVE may be set here; INVITED and SUSPENDED are not managed by this endpoint. */
    public OrganizationMembershipView changeStatus(
            UUID actorId, UUID organizationId, UUID membershipId, MembershipStatus newStatus) {
        if (newStatus != MembershipStatus.ACTIVE && newStatus != MembershipStatus.INACTIVE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Membership status must be ACTIVE or INACTIVE");
        }
        lockOrganization(organizationId);
        OrganizationMembership actor = access.requireMembershipManager(actorId, organizationId);
        OrganizationMembership target = requireMembership(organizationId, membershipId);

        access.requireCanManage(actor, target);
        requireNotSuspended(target);

        if (newStatus == MembershipStatus.INACTIVE && isActiveOwner(target)) {
            requireAnotherActiveOwner(organizationId);
        }

        target.changeStatus(newStatus);
        return OrganizationMembershipView.from(target, OrganizationMembershipView.mayViewEmails(actor.getRole()));
    }

    public void remove(UUID actorId, UUID organizationId, UUID membershipId) {
        lockOrganization(organizationId);
        OrganizationMembership actor = access.requireMembershipManager(actorId, organizationId);
        OrganizationMembership target = requireMembership(organizationId, membershipId);

        access.requireCanManage(actor, target);
        requireNotSuspended(target);

        if (isActiveOwner(target)) {
            requireAnotherActiveOwner(organizationId);
        }

        memberships.delete(target);
    }

    // ----- membership state helpers (role rules live in OrganizationAccessService) -----------------

    /** A suspended membership is frozen at organization level; only platform administration may change it. */
    private void requireNotSuspended(OrganizationMembership target) {
        if (target.getStatus() == MembershipStatus.SUSPENDED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "A suspended membership can only be changed by a platform administrator");
        }
    }

    // ----- last-owner protection ---------------------------------------------------------------

    private static boolean isActiveOwner(OrganizationMembership membership) {
        return membership.getRole() == OrganizationRole.ORGANIZATION_OWNER
                && membership.getStatus() == MembershipStatus.ACTIVE;
    }

    /** Called before an active owner is demoted, deactivated or removed. Blocks the change if it is the last one. */
    private void requireAnotherActiveOwner(UUID organizationId) {
        long activeOwners = memberships.countByOrganizationIdAndRoleAndStatus(
                organizationId, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        if (activeOwners <= 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Organization must keep at least one active owner");
        }
    }

    // ----- lookups -------------------------------------------------------------------------------

    private Organization lockOrganization(UUID organizationId) {
        return organizations.findByIdForUpdate(organizationId)
                .orElseThrow(() -> notFound("Organization not found"));
    }

    private OrganizationMembership requireMembership(UUID organizationId, UUID membershipId) {
        return memberships.findByIdAndOrganizationId(membershipId, organizationId)
                .orElseThrow(() -> notFound("Membership not found"));
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private static ResponseStatusException duplicateMembership() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "User is already a member of this organization");
    }
}
