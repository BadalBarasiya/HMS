package com.hotelmanagement.hotel;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;

/**
 * The floor filter must hand the supplied text to the database unchanged and let the database lowercase both sides.
 * (How PostgreSQL lowercases non-ASCII text is checked against the real database in
 * HotelModulePersistenceIntegrationTest; here we only prove Java does not do it.)
 */
@SuppressWarnings({"unchecked", "rawtypes"})
class RoomSpecificationsTest {

    private final Root<Room> root = mock(Root.class);
    private final CriteriaQuery<?> query = mock(CriteriaQuery.class);
    private final CriteriaBuilder cb = mock(CriteriaBuilder.class);
    private final Path floorPath = mock(Path.class);
    private final Path hotelPath = mock(Path.class);
    private final Path hotelIdPath = mock(Path.class);
    private final Predicate hotelPredicate = mock(Predicate.class);
    private final Predicate floorPredicate = mock(Predicate.class);
    private final Predicate nullPredicate = mock(Predicate.class);
    private final Predicate combined = mock(Predicate.class);
    private final UUID hotelId = UUID.randomUUID();

    RoomSpecificationsTest() {
        when(root.get("hotel")).thenReturn(hotelPath);
        when(hotelPath.get("id")).thenReturn(hotelIdPath);
        when(root.get("floor")).thenReturn(floorPath);
        when(cb.equal(hotelIdPath, hotelId)).thenReturn(hotelPredicate);
        when(cb.isNull(floorPath)).thenReturn(nullPredicate);
        when(cb.and(any(Predicate[].class))).thenReturn(combined);
    }

    private void expectFloorComparison(String suppliedFloor) {
        Expression<String> storedLower = mock(Expression.class);
        Expression<String> suppliedLiteral = mock(Expression.class);
        Expression<String> suppliedLower = mock(Expression.class);
        when(cb.lower(floorPath)).thenReturn(storedLower);
        when(cb.literal(suppliedFloor)).thenReturn(suppliedLiteral);
        when(cb.lower(suppliedLiteral)).thenReturn(suppliedLower);
        when(cb.equal(storedLower, suppliedLower)).thenReturn(floorPredicate);
    }

    private Predicate build(String floor, boolean noFloor) {
        Specification<Room> specification = RoomSpecifications.matching(hotelId, null, floor, noFloor, null, null);
        return specification.toPredicate(root, query, cb);
    }

    @Test
    void mixedCaseAsciiIsLowercasedOnBothSidesByTheDatabase() {
        expectFloorComparison("gROUND Floor");

        build("gROUND Floor", false);

        verify(cb).literal("gROUND Floor");            // the text goes to the database exactly as supplied
        verify(cb, times(2)).lower(any());             // lower(stored floor) and lower(supplied literal)
        verify(cb).equal(any(Expression.class), any(Expression.class));
    }

    @Test
    void aNonAsciiFloorIsNotLowercasedInJava() {
        expectFloorComparison("ÉTAGE");

        build("ÉTAGE", false);

        verify(cb).literal("ÉTAGE");
        verify(cb, never()).literal("étage");          // what Java's toLowerCase would have produced
    }

    @Test
    void noFloorMatchesNullFloorsAndIgnoresAFloorText() {
        build("Anything", true);

        verify(cb).isNull(floorPath);
        verify(cb, never()).lower(any());
        verify(cb, never()).literal(anyString());
    }

    @Test
    void noFloorFilterAtAllLeavesTheFloorUntouched() {
        build(null, false);

        verify(cb, never()).lower(any());
        verify(cb, never()).literal(anyString());
        verify(cb, never()).isNull(any());
    }
}
