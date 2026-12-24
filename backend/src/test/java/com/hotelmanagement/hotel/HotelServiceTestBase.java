package com.hotelmanagement.hotel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditEventRepository;
import com.hotelmanagement.organization.MembershipStatus;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationAccessService;
import com.hotelmanagement.organization.OrganizationMembership;
import com.hotelmanagement.organization.OrganizationMembershipRepository;
import com.hotelmanagement.organization.OrganizationRepository;
import com.hotelmanagement.organization.OrganizationRole;
import com.hotelmanagement.user.User;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Shared setup for the hotel, room type and room service tests. The real OrganizationAccessService and HotelLocator
 * run over mocked repositories, so the role, tenant and locking rules are exercised, not stubbed away.
 */
abstract class HotelServiceTestBase {

    protected final OrganizationRepository organizations = mock(OrganizationRepository.class);
    protected final HotelRepository hotels = mock(HotelRepository.class);
    protected final RoomRepository rooms = mock(RoomRepository.class);
    protected final RoomTypeRepository roomTypes = mock(RoomTypeRepository.class);
    protected final AuditEventRepository audits = mock(AuditEventRepository.class);
    protected final OrganizationMembershipRepository memberships = mock(OrganizationMembershipRepository.class);
    protected final OrganizationAccessService access = new OrganizationAccessService(memberships);
    protected final HotelLockTimeout lockTimeout = mock(HotelLockTimeout.class);
    protected final HotelLocator locator = new HotelLocator(access, hotels, lockTimeout);

    protected final Organization organization = new Organization("Acme");
    protected UUID owner;
    protected Hotel hotel;

    @BeforeEach
    void baseSetUp() {
        owner = actorWith(organization, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
        hotel = new Hotel(organization, "HTL-001", "Central");
        stubHotel(hotel);
    }

    /** Creates a user with the given membership in the organization and returns the user's id. */
    protected UUID actorWith(Organization in, OrganizationRole role, MembershipStatus status) {
        User user = new User("Actor", "actor-" + UUID.randomUUID() + "@example.com", "hash");
        OrganizationMembership membership = new OrganizationMembership(user, in, role, status);
        when(memberships.findByUserIdAndOrganizationId(user.getId(), in.getId())).thenReturn(Optional.of(membership));
        return user.getId();
    }

    /** Makes the hotel findable, locked or not, inside its own organization only. */
    protected void stubHotel(Hotel target) {
        UUID organizationId = target.getOrganization().getId();
        when(hotels.findByIdAndOrganizationId(target.getId(), organizationId)).thenReturn(Optional.of(target));
        when(hotels.findByIdAndOrganizationIdForUpdate(target.getId(), organizationId)).thenReturn(Optional.of(target));
    }

    protected List<AuditEvent> savedAudits() {
        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits, atLeast(0)).save(captor.capture());
        return captor.getAllValues();
    }

    protected static void assertStatus(HttpStatus expected, Executable action) {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class, action);
        assertEquals(expected.value(), exception.getStatusCode().value());
    }

    protected static void assertConflict(String code, Executable action) {
        HotelConflictException exception = assertThrows(HotelConflictException.class, action);
        assertEquals(code, exception.getCode());
    }
}
