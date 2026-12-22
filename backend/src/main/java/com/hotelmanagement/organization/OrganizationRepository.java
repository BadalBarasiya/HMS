package com.hotelmanagement.organization;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrganizationRepository extends JpaRepository<Organization, UUID> {

    /** Loads the organization with a row lock so membership changes for one organization run one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Organization o where o.id = :id")
    Optional<Organization> findByIdForUpdate(@Param("id") UUID id);

    /** Organizations where the user has a membership with the given status, by name. Used to scope the list. */
    @Query("select m.organization from OrganizationMembership m "
            + "where m.user.id = :userId and m.status = :status order by m.organization.name")
    List<Organization> findByMemberUserIdAndStatus(
            @Param("userId") UUID userId, @Param("status") MembershipStatus status);
}
