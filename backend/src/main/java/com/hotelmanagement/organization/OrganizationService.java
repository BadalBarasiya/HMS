package com.hotelmanagement.organization;

import com.hotelmanagement.hotel.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class OrganizationService {
    private final OrganizationRepository organizations;
    private final HotelRepository hotels;

    public OrganizationService(OrganizationRepository organizations, HotelRepository hotels) {
        this.organizations = organizations;
        this.hotels = hotels;
    }
    public List<OrganizationView> list() {
        return organizations.findAll().stream().map(OrganizationView::from).toList();
    }
    private Organization requireOrganization(UUID id) {
        return organizations.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));
    }
    public List<HotelView> listHotels(UUID id) {
        requireOrganization(id);
        return hotels.findByOrganizationIdOrderByName(id).stream().map(HotelView::from).toList();
    }
    @Transactional
    public HotelView createHotel(UUID id, String name) {
        return HotelView.from(hotels.save(new Hotel(requireOrganization(id), name.trim())));
    }
    @Transactional
    public OrganizationView renameOrganization(UUID id, String name) {
        Organization organization = requireOrganization(id);
        organization.rename(name.trim());
        return OrganizationView.from(organization);
    }
    @Transactional
    public HotelView renameHotel(UUID organizationId, UUID hotelId, String name) {
        Hotel hotel = requireHotel(organizationId, hotelId);
        hotel.rename(name.trim());
        return HotelView.from(hotel);
    }
    private Hotel requireHotel(UUID organizationId, UUID hotelId) {
        return hotels.findByIdAndOrganizationId(hotelId, organizationId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Hotel not found"));
    }
    public HotelView getHotel(UUID organizationId, UUID hotelId) {
        return HotelView.from(requireHotel(organizationId, hotelId));
    }
    @Transactional
    public HotelView changeHotelStatus(UUID organizationId, UUID hotelId, boolean active) {
        Hotel hotel = requireHotel(organizationId, hotelId);
        hotel.changeStatus(active);
        return HotelView.from(hotel);
    }
}
