package com.hotelmanagement.hotel;

import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;

/**
 * Builds the room list filter. The hotel is always part of it, so a room list can never cross hotels. Every other
 * filter is optional; a filter that is null is simply left out.
 */
public final class RoomSpecifications {

    private RoomSpecifications() {}

    /**
     * @param floor matched case-insensitively against the stored floor label; the caller strips it and passes null
     *              for "any floor". Rooms with no floor are found with {@link #noFloor}. Both sides are lowercased by
     *              the database ({@code lower(floor) = lower(?)}), never in Java, so the comparison follows
     *              PostgreSQL's own case rules (which depend on the database locale) for non-ASCII text such as
     *              "Étage". Java's and PostgreSQL's Unicode lowercasing can differ, so Java must not pre-lowercase.
     */
    public static Specification<Room> matching(
            UUID hotelId, UUID roomTypeId, String floor, boolean noFloor, RoomStatus status, Boolean active) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("hotel").get("id"), hotelId));
            if (roomTypeId != null) {
                predicates.add(cb.equal(root.get("roomType").get("id"), roomTypeId));
            }
            if (noFloor) {
                predicates.add(cb.isNull(root.get("floor")));
            } else if (floor != null) {
                predicates.add(cb.equal(cb.lower(root.<String>get("floor")), cb.lower(cb.literal(floor))));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (active != null) {
                predicates.add(cb.equal(root.get("active"), active));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
