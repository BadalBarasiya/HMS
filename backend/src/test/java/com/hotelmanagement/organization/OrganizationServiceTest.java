package com.hotelmanagement.organization;

import com.hotelmanagement.hotel.Hotel;
import com.hotelmanagement.hotel.HotelRepository;
import com.hotelmanagement.user.User;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Organization and hotel service tests. The real OrganizationAccessService runs over a mocked
 * membership repository, so the role and tenant rules are exercised, not stubbed away.
 */
class OrganizationServiceTest {
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final HotelRepository hotels = mock(HotelRepository.class);
    private final OrganizationMembershipRepository memberships = mock(OrganizationMembershipRepository.class);
    private final OrganizationService service =
        new OrganizationService(organizations, hotels, new OrganizationAccessService(memberships));

    /** Creates a user with the given membership in the organization and returns the user's id. */
    private UUID actorWith(Organization organization, OrganizationRole role, MembershipStatus status) {
        User user = new User("Actor", "actor-" + UUID.randomUUID() + "@example.com", "hash");
        OrganizationMembership membership = new OrganizationMembership(user, organization, role, status);
        when(memberships.findByUserIdAndOrganizationId(user.getId(), organization.getId()))
            .thenReturn(Optional.of(membership));
        return user.getId();
    }

    private UUID owner(Organization organization) {
        return actorWith(organization, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE);
    }

    private static void assertStatus(HttpStatus expected, Executable action) {
        ResponseStatusException exception = assertThrows(ResponseStatusException.class, action);
        assertEquals(expected.value(), exception.getStatusCode().value());
    }

    private Hotel existingHotel(Organization organization) {
        Hotel hotel = new Hotel(organization, "Central");
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        when(hotels.findByIdAndOrganizationId(hotel.getId(), organization.getId())).thenReturn(Optional.of(hotel));
        return hotel;
    }

    // ----- original behavior, now performed by an organization owner ---------------------------------

    @Test
    void createsHotelForExistingOrganization() {
        Organization organization = new Organization("Acme");
        UUID actor = owner(organization);
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        when(hotels.save(any(Hotel.class))).thenAnswer(call -> call.getArgument(0));
        var result = service.createHotel(actor, organization.getId(), "  Central  ");
        assertEquals(organization.getId(), result.organizationId());
        assertEquals("Central", result.name());
    }

    @Test
    void rejectsUnknownOrganization() {
        assertThrows(ResponseStatusException.class,
            () -> service.createHotel(UUID.randomUUID(), UUID.randomUUID(), "Central"));
        verifyNoInteractions(hotels);
    }

    @Test
    void listsHotelsForRequestedOrganization() {
        Organization organization = new Organization("Acme");
        UUID actor = owner(organization);
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        when(hotels.findByOrganizationIdOrderByName(organization.getId()))
            .thenReturn(List.of(new Hotel(organization, "Central")));
        assertEquals("Central", service.listHotels(actor, organization.getId()).getFirst().name());
    }

    @Test
    void renamesOrganization() {
        Organization organization = new Organization("Acme");
        UUID actor = owner(organization);
        when(organizations.findById(organization.getId())).thenReturn(Optional.of(organization));
        assertEquals("Harbor Group",
            service.renameOrganization(actor, organization.getId(), "  Harbor Group  ").name());
    }

    @Test
    void renamesHotelWithinOrganization() {
        Organization organization = new Organization("Acme");
        UUID actor = owner(organization);
        Hotel hotel = existingHotel(organization);
        assertEquals("Harbor", service.renameHotel(actor, organization.getId(), hotel.getId(), " Harbor ").name());
    }

    @Test
    void rejectsHotelMissingFromRequestedOrganization() {
        Organization organization = new Organization("Acme");
        UUID actor = owner(organization);
        assertThrows(ResponseStatusException.class,
            () -> service.renameHotel(actor, organization.getId(), UUID.randomUUID(), "Harbor"));
    }

    @Test
    void changesHotelStatus() {
        Organization organization = new Organization("Acme");
        UUID actor = owner(organization);
        Hotel hotel = existingHotel(organization);
        assertFalse(service.changeHotelStatus(actor, organization.getId(), hotel.getId(), false).active());
        assertTrue(service.changeHotelStatus(actor, organization.getId(), hotel.getId(), true).active());
    }

    // ----- listing is scoped to the user's own organizations -------------------------------------------

    @Test
    void listReturnsOnlyOrganizationsWhereTheUserIsAnActiveMember() {
        Organization mine = new Organization("Mine");
        UUID actor = UUID.randomUUID();
        when(organizations.findByMemberUserIdAndStatus(actor, MembershipStatus.ACTIVE)).thenReturn(List.of(mine));

        List<OrganizationView> result = service.list(actor);

        assertEquals(1, result.size());
        assertEquals(mine.getId(), result.getFirst().id());
        verify(organizations, never()).findAll();
    }

    @Test
    void userWithNoActiveMembershipsSeesNoOrganizations() {
        UUID actor = UUID.randomUUID();
        when(organizations.findByMemberUserIdAndStatus(actor, MembershipStatus.ACTIVE)).thenReturn(List.of());
        assertTrue(service.list(actor).isEmpty());
    }

    // ----- plain members: see their organization, never its hotels ---------------------------------------

    @Test
    void organizationMemberCannotUseAnyHotelEndpoint() {
        Organization organization = new Organization("Acme");
        UUID member = actorWith(organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        UUID orgId = organization.getId();
        UUID hotelId = UUID.randomUUID();

        assertStatus(HttpStatus.FORBIDDEN, () -> service.listHotels(member, orgId));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.createHotel(member, orgId, "New"));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.getHotel(member, orgId, hotelId));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.renameHotel(member, orgId, hotelId, "New"));
        assertStatus(HttpStatus.FORBIDDEN, () -> service.changeHotelStatus(member, orgId, hotelId, false));
        verifyNoInteractions(hotels);
    }

    @Test
    void organizationMemberCannotRenameTheOrganization() {
        Organization organization = new Organization("Acme");
        UUID member = actorWith(organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.ACTIVE);
        assertStatus(HttpStatus.FORBIDDEN, () -> service.renameOrganization(member, organization.getId(), "Hijacked"));
        assertEquals("Acme", organization.getName());
    }

    // ----- admins: manage hotels, cannot rename the organization --------------------------------------------

    @Test
    void adminCanManageHotelsOfTheirOrganization() {
        Organization organization = new Organization("Acme");
        UUID admin = actorWith(organization, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        Hotel hotel = existingHotel(organization);
        when(hotels.save(any(Hotel.class))).thenAnswer(call -> call.getArgument(0));
        when(hotels.findByOrganizationIdOrderByName(organization.getId())).thenReturn(List.of(hotel));
        UUID orgId = organization.getId();

        assertEquals(1, service.listHotels(admin, orgId).size());
        assertEquals("Annex", service.createHotel(admin, orgId, "Annex").name());
        assertEquals(hotel.getId(), service.getHotel(admin, orgId, hotel.getId()).id());
        assertEquals("Harbor", service.renameHotel(admin, orgId, hotel.getId(), "Harbor").name());
        assertFalse(service.changeHotelStatus(admin, orgId, hotel.getId(), false).active());
    }

    @Test
    void adminCannotRenameTheOrganization() {
        Organization organization = new Organization("Acme");
        UUID admin = actorWith(organization, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.ACTIVE);
        assertStatus(HttpStatus.FORBIDDEN, () -> service.renameOrganization(admin, organization.getId(), "Hijacked"));
        assertEquals("Acme", organization.getName());
    }

    // ----- inactive memberships have no access at all ---------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"INACTIVE", "INVITED", "SUSPENDED"})
    void nonActiveMembershipsGetNotFoundOnEveryOperation(MembershipStatus status) {
        Organization organization = new Organization("Acme");
        UUID actor = actorWith(organization, OrganizationRole.ORGANIZATION_OWNER, status);
        UUID orgId = organization.getId();
        UUID hotelId = UUID.randomUUID();

        assertStatus(HttpStatus.NOT_FOUND, () -> service.renameOrganization(actor, orgId, "Hijacked"));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.listHotels(actor, orgId));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.createHotel(actor, orgId, "New"));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.getHotel(actor, orgId, hotelId));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.renameHotel(actor, orgId, hotelId, "New"));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.changeHotelStatus(actor, orgId, hotelId, false));
        verifyNoInteractions(hotels);
        assertEquals("Acme", organization.getName());
    }

    // ----- tenant isolation -----------------------------------------------------------------------------------

    @Test
    void ownerOfAnotherOrganizationGetsNotFoundOnEveryOperation() {
        Organization mine = new Organization("Mine");
        Organization theirs = new Organization("Theirs");
        UUID actor = owner(mine);
        UUID theirOrgId = theirs.getId();
        UUID hotelId = UUID.randomUUID();

        assertStatus(HttpStatus.NOT_FOUND, () -> service.renameOrganization(actor, theirOrgId, "Hijacked"));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.listHotels(actor, theirOrgId));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.createHotel(actor, theirOrgId, "New"));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.getHotel(actor, theirOrgId, hotelId));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.renameHotel(actor, theirOrgId, hotelId, "New"));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.changeHotelStatus(actor, theirOrgId, hotelId, false));
        verifyNoInteractions(hotels);
    }

    @Test
    void hotelOfAnotherOrganizationCannotBeReachedThroughMyOrganizationPath() {
        Organization mine = new Organization("Mine");
        Organization theirs = new Organization("Theirs");
        UUID actor = owner(mine);
        Hotel theirHotel = new Hotel(theirs, "Their Hotel");
        // The hotel exists, but not inside my organization, so the scoped lookup finds nothing.
        when(hotels.findByIdAndOrganizationId(theirHotel.getId(), mine.getId())).thenReturn(Optional.empty());

        assertStatus(HttpStatus.NOT_FOUND, () -> service.getHotel(actor, mine.getId(), theirHotel.getId()));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.renameHotel(actor, mine.getId(), theirHotel.getId(), "x"));
        assertStatus(HttpStatus.NOT_FOUND,
            () -> service.changeHotelStatus(actor, mine.getId(), theirHotel.getId(), false));
        assertEquals("Their Hotel", theirHotel.getName());
        assertTrue(theirHotel.isActive());
    }
}
