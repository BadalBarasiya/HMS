package com.hotelmanagement.hotel;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RoomRepository extends JpaRepository<Room, UUID>, JpaSpecificationExecutor<Room> {

    /** A room only counts as found when it belongs to this hotel. */
    @EntityGraph(attributePaths = {"roomType"})
    Optional<Room> findByIdAndHotelId(UUID id, UUID hotelId);

    /** Filtered list (see {@link RoomSpecifications}); the room type is loaded in the same query. */
    @Override
    @EntityGraph(attributePaths = {"roomType"})
    List<Room> findAll(Specification<Room> specification, Sort sort);

    long countByHotelId(UUID hotelId);

    long countByHotelIdAndActive(UUID hotelId, boolean active);

    long countByRoomTypeIdAndActiveTrue(UUID roomTypeId);

    boolean existsByHotelIdAndStatus(UUID hotelId, RoomStatus status);

    /** Room numbers are unique per hotel regardless of case or floor (matches the lower(room_number) unique index). */
    @Query("select count(r) > 0 from Room r where r.hotel.id = :hotelId and lower(r.roomNumber) = lower(:roomNumber)")
    boolean existsByHotelAndRoomNumber(@Param("hotelId") UUID hotelId, @Param("roomNumber") String roomNumber);

    @Query("select count(r) > 0 from Room r where r.hotel.id = :hotelId and lower(r.roomNumber) = lower(:roomNumber)"
            + " and r.id <> :excludeId")
    boolean existsByHotelAndRoomNumberExcluding(
            @Param("hotelId") UUID hotelId, @Param("roomNumber") String roomNumber, @Param("excludeId") UUID excludeId);

    /** Active rooms of a hotel per status. Statuses with no rooms are absent. */
    @Query("select r.status as status, count(r) as total from Room r "
            + "where r.hotel.id = :hotelId and r.active = true group by r.status")
    List<StatusCount> countActiveByStatus(@Param("hotelId") UUID hotelId);

    /**
     * Active rooms of a hotel per floor. Floors that differ only in letter case are one group; {@code label} is
     * the alphabetically first spelling in use. Rooms without a floor form one group with a null key.
     */
    @Query("select lower(r.floor) as floorKey, min(r.floor) as label, count(r) as total from Room r "
            + "where r.hotel.id = :hotelId and r.active = true group by lower(r.floor)")
    List<FloorCount> countActiveByFloor(@Param("hotelId") UUID hotelId);

    /** Every room of an organization's hotels, counted per hotel, status and active flag (for the hotel list). */
    @Query("select r.hotel.id as hotelId, r.status as status, r.active as active, count(r) as total from Room r "
            + "where r.hotel.organization.id = :organizationId group by r.hotel.id, r.status, r.active")
    List<HotelRoomCount> countByOrganization(@Param("organizationId") UUID organizationId);

    @Query("select r.hotel.id as hotelId, r.status as status, r.active as active, count(r) as total from Room r "
            + "where r.hotel.id = :hotelId group by r.hotel.id, r.status, r.active")
    List<HotelRoomCount> countByHotel(@Param("hotelId") UUID hotelId);

    interface HotelRoomCount {
        UUID getHotelId();
        RoomStatus getStatus();
        Boolean getActive();
        long getTotal();
    }

    interface StatusCount {
        RoomStatus getStatus();
        long getTotal();
    }

    interface FloorCount {
        String getFloorKey();
        String getLabel();
        long getTotal();
    }
}
