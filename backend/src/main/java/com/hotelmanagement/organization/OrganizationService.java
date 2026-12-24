package com.hotelmanagement.organization;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Organization operations (hotel operations live in HotelService). Every method takes the acting user's id (from the security
 * principal) and checks it through {@link OrganizationAccessService} before touching any data:
 * organizations are listed only for their active members and renaming an organization is owner-only.
 */
@Service
@Transactional(readOnly = true)
public class OrganizationService {
    private final OrganizationRepository organizations;
    private final OrganizationAccessService access;

    public OrganizationService(OrganizationRepository organizations, OrganizationAccessService access) {
        this.organizations = organizations;
        this.access = access;
    }
    /** Only organizations where the user is an ACTIVE member, in any role. */
    public List<OrganizationView> list(UUID actorId) {
        return organizations.findByMemberUserIdAndStatus(actorId, MembershipStatus.ACTIVE).stream()
                .map(OrganizationView::from).toList();
    }
    private Organization requireOrganization(UUID id) {
        return organizations.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));
    }
    @Transactional
    public OrganizationView renameOrganization(UUID actorId, UUID id, String name) {
        access.requireOwner(actorId, id);
        Organization organization = requireOrganization(id);
        organization.rename(name.trim());
        return OrganizationView.from(organization);
    }
}
