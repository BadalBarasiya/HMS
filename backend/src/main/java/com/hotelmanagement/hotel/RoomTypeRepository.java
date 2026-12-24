package com.hotelmanagement.hotel;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RoomTypeRepository extends JpaRepository<RoomType, UUID> {

    List<RoomType> findByHotelIdOrderByName(UUID hotelId);

    /** A room type only counts as found when it belongs to this hotel. */
    Optional<RoomType> findByIdAndHotelId(UUID id, UUID hotelId);

    long countByHotelId(UUID hotelId);

    long countByHotelIdAndActiveTrue(UUID hotelId);

    /** Names are unique per hotel regardless of case (matches the lower(name) unique index). */
    @Query("select count(t) > 0 from RoomType t where t.hotel.id = :hotelId and lower(t.name) = lower(:name)")
    boolean existsByHotelAndName(@Param("hotelId") UUID hotelId, @Param("name") String name);

    @Query("select count(t) > 0 from RoomType t where t.hotel.id = :hotelId and lower(t.name) = lower(:name)"
            + " and t.id <> :excludeId")
    boolean existsByHotelAndNameExcluding(
            @Param("hotelId") UUID hotelId, @Param("name") String name, @Param("excludeId") UUID excludeId);

    /** Active room types per hotel for a whole organization (for the hotel list). */
    @Query("select t.hotel.id as hotelId, count(t) as total from RoomType t "
            + "where t.hotel.organization.id = :organizationId and t.active = true group by t.hotel.id")
    List<HotelTypeCount> countActiveByOrganization(@Param("organizationId") UUID organizationId);

    interface HotelTypeCount {
        UUID getHotelId();
        long getTotal();
    }
}
