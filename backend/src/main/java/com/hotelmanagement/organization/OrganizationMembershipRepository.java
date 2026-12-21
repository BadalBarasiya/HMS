package com.hotelmanagement.organization;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrganizationMembershipRepository extends JpaRepository<OrganizationMembership, UUID> {
    List<OrganizationMembership> findByUserId(UUID userId);
    List<OrganizationMembership> findByOrganizationId(UUID organizationId);
    Optional<OrganizationMembership> findByUserIdAndOrganizationId(UUID userId, UUID organizationId);
    List<OrganizationMembership> findByUserIdAndStatus(UUID userId, MembershipStatus status);
    Optional<OrganizationMembership> findByIdAndOrganizationId(UUID id, UUID organizationId);
    List<OrganizationMembership> findByOrganizationIdOrderByCreatedAtAsc(UUID organizationId);
    long countByOrganizationIdAndRoleAndStatus(UUID organizationId, OrganizationRole role, MembershipStatus status);
}
