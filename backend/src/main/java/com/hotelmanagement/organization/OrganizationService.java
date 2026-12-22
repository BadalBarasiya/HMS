package com.hotelmanagement.organization;

import com.hotelmanagement.hotel.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Organization and hotel operations. Every method takes the acting user's id (from the security
 * principal) and checks it through {@link OrganizationAccessService} before touching any data:
 * organizations are listed only for their active members, renaming an organization is owner-only,
 * and all hotel operations are for owners and admins of that organization.
 */
@Service
@Transactional(readOnly = true)
public class OrganizationService {
    private final OrganizationRepository organizations;
    private final HotelRepository hotels;
    private final OrganizationAccessService access;

    public OrganizationService(OrganizationRepository organizations, HotelRepository hotels,
                               OrganizationAccessService access) {
        this.organizations = organizations;
        this.hotels = hotels;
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
    public List<HotelView> listHotels(UUID actorId, UUID id) {
        access.requireHotelManager(actorId, id);
        requireOrganization(id);
        return hotels.findByOrganizationIdOrderByName(id).stream().map(HotelView::from).toList();
    }
    @Transactional
    public HotelView createHotel(UUID actorId, UUID id, String name) {
        access.requireHotelManager(actorId, id);
        return HotelView.from(hotels.save(new Hotel(requireOrganization(id), name.trim())));
    }
    @Transactional
    public OrganizationView renameOrganization(UUID actorId, UUID id, String name) {
        access.requireOwner(actorId, id);
        Organization organization = requireOrganization(id);
        organization.rename(name.trim());
        return OrganizationView.from(organization);
    }
    @Transactional
    public HotelView renameHotel(UUID actorId, UUID organizationId, UUID hotelId, String name) {
        access.requireHotelManager(actorId, organizationId);
        Hotel hotel = requireHotel(organizationId, hotelId);
        hotel.rename(name.trim());
        return HotelView.from(hotel);
    }
    private Hotel requireHotel(UUID organizationId, UUID hotelId) {
        return hotels.findByIdAndOrganizationId(hotelId, organizationId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Hotel not found"));
    }
    public HotelView getHotel(UUID actorId, UUID organizationId, UUID hotelId) {
        access.requireHotelManager(actorId, organizationId);
        return HotelView.from(requireHotel(organizationId, hotelId));
    }
    @Transactional
    public HotelView changeHotelStatus(UUID actorId, UUID organizationId, UUID hotelId, boolean active) {
        access.requireHotelManager(actorId, organizationId);
        Hotel hotel = requireHotel(organizationId, hotelId);
        hotel.changeStatus(active);
        return HotelView.from(hotel);
    }
}
