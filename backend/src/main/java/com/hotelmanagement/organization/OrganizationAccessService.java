package com.hotelmanagement.organization;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Decides whether the authenticated user may act inside an organization.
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
 * <p>Organization membership never grants hotel access by itself: managing hotels requires the owner
 * or admin role. Plain members get no hotel access until hotel memberships exist.
 */
@Service
@Transactional(readOnly = true)
public class OrganizationAccessService {

    private static final Set<OrganizationRole> OWNER_ONLY = EnumSet.of(OrganizationRole.ORGANIZATION_OWNER);
    private static final Set<OrganizationRole> OWNER_OR_ADMIN =
            EnumSet.of(OrganizationRole.ORGANIZATION_OWNER, OrganizationRole.ORGANIZATION_ADMIN);

    private final OrganizationMembershipRepository memberships;

    public OrganizationAccessService(OrganizationMembershipRepository memberships) {
        this.memberships = memberships;
    }

    /** Only an owner may do this (renaming the organization). */
    public OrganizationMembership requireOwner(UUID actorId, UUID organizationId) {
        return require(actorId, organizationId, OWNER_ONLY);
    }

    /** An owner or an admin may do this (everything about the organization's hotels). */
    public OrganizationMembership requireHotelManager(UUID actorId, UUID organizationId) {
        return require(actorId, organizationId, OWNER_OR_ADMIN);
    }

    private OrganizationMembership require(UUID actorId, UUID organizationId, Set<OrganizationRole> allowedRoles) {
        OrganizationMembership membership = memberships.findByUserIdAndOrganizationId(actorId, organizationId)
                .filter(found -> found.getStatus() == MembershipStatus.ACTIVE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));

        if (!allowedRoles.contains(membership.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Your organization role does not allow this action");
        }
        return membership;
    }
}
