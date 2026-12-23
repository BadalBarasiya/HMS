package com.hotelmanagement.organization;

import com.hotelmanagement.testsupport.RequireTestDatabase;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest
@Transactional
class OrganizationMembershipPersistenceTest {
    @Autowired UserRepository users;
    @Autowired OrganizationRepository organizations;
    @Autowired OrganizationMembershipRepository memberships;
    @PersistenceContext EntityManager entityManager;

    private User newUser() {
        return users.saveAndFlush(new User("Test User", UUID.randomUUID() + "@example.com", "test-placeholder"));
    }

    @Test
    void rejectsDuplicateMembership() {
        User user = newUser();
        Organization organization = organizations.saveAndFlush(new Organization("Test Organization"));
        memberships.saveAndFlush(new OrganizationMembership(user, organization, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE));
        assertThrows(DataIntegrityViolationException.class, () -> memberships.saveAndFlush(
            new OrganizationMembership(user, organization, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.INVITED)));
    }

    @Test
    void allowsUserToBelongToMultipleOrganizations() {
        User user = newUser();
        Organization first = organizations.saveAndFlush(new Organization("First Organization"));
        Organization second = organizations.saveAndFlush(new Organization("Second Organization"));
        memberships.saveAndFlush(new OrganizationMembership(user, first, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE));
        memberships.saveAndFlush(new OrganizationMembership(user, second, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.INVITED));
        assertEquals(2, memberships.findByUserId(user.getId()).size());
        assertTrue(memberships.findByUserIdAndOrganizationId(user.getId(), first.getId()).isPresent());
        assertTrue(memberships.findByUserIdAndOrganizationId(user.getId(), second.getId()).isPresent());
    }

    @Test
    void theMemberListCarriesEveryStatusLoadsTheUsersAndStaysInsideTheOrganization() {
        Organization organization = organizations.saveAndFlush(new Organization("Listed Organization"));
        Organization other = organizations.saveAndFlush(new Organization("Other Organization"));
        User owner = users.saveAndFlush(new User("Olivia Owner", UUID.randomUUID() + "@example.com", "test-placeholder"));
        User inactive = users.saveAndFlush(new User("Ivan Inactive", UUID.randomUUID() + "@example.com", "test-placeholder"));
        User suspended = users.saveAndFlush(new User("Sara Suspended", UUID.randomUUID() + "@example.com", "test-placeholder"));
        User invited = users.saveAndFlush(new User("Ian Invited", UUID.randomUUID() + "@example.com", "test-placeholder"));
        User elsewhere = users.saveAndFlush(new User("Elsa Elsewhere", UUID.randomUUID() + "@example.com", "test-placeholder"));
        memberships.saveAndFlush(new OrganizationMembership(owner, organization, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE));
        memberships.saveAndFlush(new OrganizationMembership(inactive, organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE));
        memberships.saveAndFlush(new OrganizationMembership(suspended, organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED));
        memberships.saveAndFlush(new OrganizationMembership(invited, organization, OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.INVITED));
        memberships.saveAndFlush(new OrganizationMembership(elsewhere, other, OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE));
        entityManager.clear();

        List<OrganizationMembership> listed = memberships.findByOrganizationIdOrderByCreatedAtAsc(organization.getId());

        assertEquals(4, listed.size());
        assertEquals(java.util.Set.of(MembershipStatus.ACTIVE, MembershipStatus.INACTIVE, MembershipStatus.SUSPENDED, MembershipStatus.INVITED),
                listed.stream().map(OrganizationMembership::getStatus).collect(java.util.stream.Collectors.toSet()));
        for (OrganizationMembership membership : listed) {
            // Loaded by the same query (entity graph), not lazily one by one.
            assertTrue(org.hibernate.Hibernate.isInitialized(membership.getUser()));
        }
        List<OrganizationMembershipView> views = listed.stream().map(membership -> OrganizationMembershipView.from(membership, true)).toList();
        assertEquals(java.util.Set.of("Olivia Owner", "Ivan Inactive", "Sara Suspended", "Ian Invited"),
                views.stream().map(OrganizationMembershipView::name).collect(java.util.stream.Collectors.toSet()));
        assertTrue(views.stream().noneMatch(view -> "Elsa Elsewhere".equals(view.name())), "another organization's member must not appear");
        assertTrue(views.stream().allMatch(view -> view.organizationId().equals(organization.getId())));
        assertEquals(owner.getEmail(), views.stream().filter(view -> "Olivia Owner".equals(view.name())).findFirst().orElseThrow().email());
    }

    @Test
    void storesMemberRoleAndInactiveStatus() {
        User user = newUser();
        Organization organization = organizations.saveAndFlush(new Organization("Member Organization"));
        OrganizationMembership membership = memberships.saveAndFlush(new OrganizationMembership(
            user, organization, OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE));
        OrganizationMembership stored = memberships.findById(membership.getId()).orElseThrow();
        assertEquals(OrganizationRole.ORGANIZATION_MEMBER, stored.getRole());
        assertEquals(MembershipStatus.INACTIVE, stored.getStatus());
    }
}
