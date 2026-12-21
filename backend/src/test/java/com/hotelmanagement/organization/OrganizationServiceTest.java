package com.hotelmanagement.organization;

import com.hotelmanagement.hotel.Hotel;
import com.hotelmanagement.hotel.HotelRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrganizationServiceTest {
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final HotelRepository hotels = mock(HotelRepository.class);
    private final OrganizationService service = new OrganizationService(organizations, hotels);

    @Test
    void createsHotelForExistingOrganization() {
        Organization organization = new Organization("Acme");
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        when(hotels.save(any(Hotel.class))).thenAnswer(call -> call.getArgument(0));
        var result = service.createHotel(organization.getId(), "  Central  ");
        assertEquals(organization.getId(), result.organizationId());
        assertEquals("Central", result.name());
    }

    @Test
    void rejectsUnknownOrganization() {
        assertThrows(ResponseStatusException.class, () -> service.createHotel(UUID.randomUUID(), "Central"));
        verifyNoInteractions(hotels);
    }

    @Test
    void listsHotelsForRequestedOrganization() {
        Organization organization = new Organization("Acme");
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        when(hotels.findByOrganizationIdOrderByName(organization.getId()))
            .thenReturn(List.of(new Hotel(organization, "Central")));
        assertEquals("Central", service.listHotels(organization.getId()).getFirst().name());
    }

    @Test
    void renamesOrganization() {
        Organization organization = new Organization("Acme");
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        assertEquals("Harbor Group", service.renameOrganization(organization.getId(), "  Harbor Group  ").name());
    }

    @Test
    void renamesHotelWithinOrganization() {
        Organization organization = new Organization("Acme");
        Hotel hotel = new Hotel(organization, "Central");
        when(hotels.findByIdAndOrganizationId(hotel.getId(), organization.getId())).thenReturn(Optional.of(hotel));
        assertEquals("Harbor", service.renameHotel(organization.getId(), hotel.getId(), " Harbor ").name());
    }

    @Test
    void rejectsHotelMissingFromRequestedOrganization() {
        assertThrows(ResponseStatusException.class,
            () -> service.renameHotel(UUID.randomUUID(), UUID.randomUUID(), "Harbor"));
    }

    @Test
    void changesHotelStatus() {
        Organization organization = new Organization("Acme");
        Hotel hotel = new Hotel(organization, "Central");
        when(hotels.findByIdAndOrganizationId(hotel.getId(), organization.getId())).thenReturn(Optional.of(hotel));
        assertFalse(service.changeHotelStatus(organization.getId(), hotel.getId(), false).active());
        assertTrue(service.changeHotelStatus(organization.getId(), hotel.getId(), true).active());
    }
}
