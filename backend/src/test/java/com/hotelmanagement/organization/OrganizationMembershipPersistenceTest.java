package com.hotelmanagement.organization;

import com.hotelmanagement.testsupport.RequireTestDatabase;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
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
