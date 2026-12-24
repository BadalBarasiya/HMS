package com.hotelmanagement.hotel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.organization.OrganizationRepository;
import com.hotelmanagement.testsupport.RequireTestDatabase;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * The V8 schema and the hotel, room type and room entities against PostgreSQL: mappings, every constraint the
 * migration adds, the composite foreign key, the code trigger, foreign-key deletion behaviour and the repository
 * queries. Runs only when RUN_POSTGRES_TESTS=true and refuses any database but hotel_management_test. Every test
 * rolls back; a statement the database rejects ends its transaction, so each rejection has its own test.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest
@Transactional
class HotelModulePersistenceIntegrationTest {

    @Autowired OrganizationRepository organizations;
    @Autowired HotelRepository hotels;
    @Autowired RoomTypeRepository roomTypes;
    @Autowired RoomRepository rooms;
    @Autowired JdbcTemplate jdbc;
    @PersistenceContext EntityManager entityManager;

    private Organization org;
    private Hotel hotel;
    private RoomType type;

    private void seed() {
        assertEquals("hotel_management_test", jdbc.queryForObject("select current_database()", String.class));
        org = organizations.saveAndFlush(new Organization("Persist Org " + UUID.randomUUID()));
        hotel = hotels.saveAndFlush(new Hotel(org, "HTL-001", "Central"));
        type = newType(hotel, "Standard");
    }

    private RoomType newType(Hotel in, String name) {
        RoomType created = new RoomType(in, name);
        created.define(name, null, null, 2, List.of(), Map.of("DOUBLE", 1));
        return roomTypes.saveAndFlush(created);
    }

    private Room newRoom(Hotel in, RoomType roomType, String number, String floor) {
        return rooms.saveAndFlush(new Room(in, roomType, number, floor, null));
    }

    private void insertRoomRow(UUID hotelId, UUID typeId, String number, String floor) {
        jdbc.update("insert into rooms (id, hotel_id, room_type_id, room_number, floor, created_at, updated_at) "
                + "values (?, ?, ?, ?, ?, now(), now())", UUID.randomUUID(), hotelId, typeId, number, floor);
    }

    private Set<UUID> idsMatching(String floor, boolean noFloor) {
        return rooms.findAll(RoomSpecifications.matching(hotel.getId(), null, floor, noFloor, null, null), Sort.by("roomNumber"))
                .stream().map(Room::getId).collect(Collectors.toSet());
    }

    /** What PostgreSQL itself says matches: lower(floor) = lower(filter), computed by the database. */
    private Set<UUID> idsPostgresSaysMatch(String filter) {
        return new HashSet<>(jdbc.queryForList(
                "select id from rooms where hotel_id = ? and lower(floor) = lower(?)", UUID.class, hotel.getId(), filter));
    }

    // ----- floor filter: lowercase is done by the database -----------------------------------------------------------

    @Test
    void floorFilterIgnoresCaseForMixedCaseAscii() {
        seed();
        Room ground = newRoom(hotel, type, "G1", "Ground Floor");
        Room shouted = newRoom(hotel, type, "G2", "GROUND FLOOR");
        Room first = newRoom(hotel, type, "F1", "First Floor");
        Room none = newRoom(hotel, type, "N1", null);
        entityManager.clear();

        assertEquals(Set.of(ground.getId(), shouted.getId()), idsMatching("gROUND floor", false));
        assertEquals(Set.of(ground.getId(), shouted.getId()), idsMatching("Ground Floor", false));
        assertEquals(Set.of(first.getId()), idsMatching("FIRST floor", false));
        assertEquals(Set.of(), idsMatching("Second Floor", false));
        assertEquals(Set.of(), idsMatching("Ground  Floor", false), "inner whitespace is part of the label");
        assertFalse(idsMatching("ground floor", false).contains(none.getId()), "a room without a floor never matches a floor");
    }

    @Test
    void noFloorFindsOnlyRoomsWithoutAFloorAndIgnoresTheFloorText() {
        seed();
        newRoom(hotel, type, "G1", "Ground Floor");
        Room none = newRoom(hotel, type, "N1", null);
        entityManager.clear();

        assertEquals(Set.of(none.getId()), idsMatching(null, true));
        assertEquals(Set.of(none.getId()), idsMatching("Ground Floor", true));
        assertEquals(2, idsMatching(null, false).size(), "no floor filter at all returns every room of the hotel");
    }

    /**
     * Non-ASCII text such as "Étage": whether "ÉTAGE" and "étage" count as the same floor is decided by PostgreSQL's
     * lower() for this database's locale, which is not always what Java's toLowerCase does. So the expected result is
     * asked from the database itself, and the filter must agree with it for every spelling. The only things asserted
     * outright are those true in every locale: a filter always finds its own exact spelling, and "Etage" (a different
     * letter) is never the same floor as "Étage".
     */
    @Test
    void nonAsciiFloorFilterAgreesWithWhatPostgresLowerSaysNotWithJava() {
        seed();
        Room accentedMixed = newRoom(hotel, type, "E1", "Étage");
        Room accentedUpper = newRoom(hotel, type, "E2", "ÉTAGE");
        Room accentedLower = newRoom(hotel, type, "E3", "étage");
        Room plain = newRoom(hotel, type, "E4", "Etage");
        newRoom(hotel, type, "E5", null);
        entityManager.clear();

        for (String filter : List.of("Étage", "ÉTAGE", "étage")) {
            assertEquals(idsPostgresSaysMatch(filter), idsMatching(filter, false), "filter " + filter);
        }
        assertTrue(idsMatching("Étage", false).contains(accentedMixed.getId()));
        assertTrue(idsMatching("ÉTAGE", false).contains(accentedUpper.getId()));
        assertTrue(idsMatching("étage", false).contains(accentedLower.getId()));
        assertFalse(idsMatching("Étage", false).contains(plain.getId()));
        assertFalse(idsMatching("Etage", false).contains(accentedMixed.getId()));
        assertTrue(idsMatching("ETAGE", false).contains(plain.getId()));
    }

    // ----- mappings ---------------------------------------------------------------------------------------------

    @Test
    void hotelDetailsRoomTypeBedsAmenitiesAndRoomRoundTripThroughTheDatabase() {
        seed();
        hotel.changeDetails("Quiet", "1 Main St", "Pune", "MH", "India", "411001", "+91 20 5550100", "desk@central.example");
        hotels.saveAndFlush(hotel);
        RoomType family = new RoomType(hotel, "Family");
        family.define("Family", "Family", "Big", 5, List.of("WiFi", "TV"), Map.of("DOUBLE", 1, "SOFA_BED", 2));
        roomTypes.saveAndFlush(family);
        Room room = newRoom(hotel, family, "G1", "Ground Floor");
        entityManager.clear();

        Hotel loadedHotel = hotels.findById(hotel.getId()).orElseThrow();
        assertEquals("HTL-001", loadedHotel.getCode());
        assertEquals("desk@central.example", loadedHotel.getEmail());
        assertEquals("411001", loadedHotel.getPostalCode());
        RoomType loadedType = roomTypes.findByIdAndHotelId(family.getId(), hotel.getId()).orElseThrow();
        assertEquals(5, loadedType.getMaxGuests());
        assertEquals(List.of("WiFi", "TV"), loadedType.getAmenities());
        assertEquals(Map.of("DOUBLE", 1, "SOFA_BED", 2), loadedType.getBeds());
        Room loadedRoom = rooms.findByIdAndHotelId(room.getId(), hotel.getId()).orElseThrow();
        assertEquals("Ground Floor", loadedRoom.getFloor());
        assertEquals(RoomStatus.AVAILABLE, loadedRoom.getStatus());
        assertEquals(0L, loadedRoom.getVersion());
        assertEquals("Family", loadedRoom.getRoomType().getName());
    }

    @Test
    void theVersionStartsAtZeroAndEveryRoomChangeAdvancesIt() {
        seed();
        Room room = newRoom(hotel, type, "V1", null);
        assertEquals(0L, room.getVersion());

        room.edit(type, "V1", "2", null);
        rooms.saveAndFlush(room);
        assertEquals(1L, room.getVersion());

        room.changeStatusManually(RoomStatus.DIRTY);
        rooms.saveAndFlush(room);
        assertEquals(2L, room.getVersion());
        assertEquals(2L, jdbc.queryForObject("select version from rooms where id = ?", Long.class, room.getId()));
    }

    @Test
    void replacingTheBedListReplacesItCompletely() {
        seed();
        type.define("Standard", null, null, 3, List.of("WiFi"), Map.of("QUEEN", 1, "SINGLE", 1));
        roomTypes.saveAndFlush(type);
        entityManager.clear();

        RoomType loaded = roomTypes.findByIdAndHotelId(type.getId(), hotel.getId()).orElseThrow();
        assertEquals(Map.of("QUEEN", 1, "SINGLE", 1), loaded.getBeds());
        assertEquals(2, jdbc.queryForObject("select count(*) from room_type_beds where room_type_id = ?", Integer.class, type.getId()));
    }

    @Test
    void anOptimisticVersionIsKeptAndIncremented() {
        seed();
        Room room = newRoom(hotel, type, "101", null);
        room.changeStatusManually(RoomStatus.DIRTY);
        rooms.saveAndFlush(room);
        assertEquals(1L, rooms.findByIdAndHotelId(room.getId(), hotel.getId()).orElseThrow().getVersion());
    }

    // ----- hotel code ---------------------------------------------------------------------------------------------

    @Test
    void aNewOrganizationStartsItsHotelCodeCounterAtZeroAndTheCounterPersists() {
        seed();
        assertEquals(0, jdbc.queryForObject("select hotel_code_seq from organizations where id = ?", Integer.class, org.getId()));

        Organization locked = organizations.findByIdForUpdate(org.getId()).orElseThrow();
        assertEquals(1, locked.nextHotelCodeNumber());
        assertEquals(2, locked.nextHotelCodeNumber());
        organizations.saveAndFlush(locked);

        assertEquals(2, jdbc.queryForObject("select hotel_code_seq from organizations where id = ?", Integer.class, org.getId()));
    }

    @Test
    void theCodeCannotBeChangedByAnUpdateButOtherColumnsCan() {
        seed();
        assertThrows(DataAccessException.class,
                () -> jdbc.update("update hotels set code = 'HTL-777' where id = ?", hotel.getId()));
    }

    @Test
    void ordinaryHotelUpdatesLeaveTheCodeAlone() {
        seed();
        hotel.rename("Harbor");
        hotel.changeStatus(false);
        hotels.saveAndFlush(hotel);
        entityManager.clear();

        Hotel loaded = hotels.findById(hotel.getId()).orElseThrow();
        assertEquals("HTL-001", loaded.getCode());
        assertEquals("Harbor", loaded.getName());
        assertFalse(loaded.isActive());
    }

    @Test
    void aCodeIsUniqueWithinAnOrganizationIgnoringCase() {
        seed();
        assertThrows(DataIntegrityViolationException.class, () -> hotels.saveAndFlush(new Hotel(org, "HTL-001", "Duplicate")));
    }

    @Test
    void aCodeInADifferentCaseIsStillADuplicateAndLowerCaseIsRejected() {
        seed();
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "insert into hotels (id, organization_id, code, name, active, created_at, updated_at) "
                        + "values (?, ?, 'htl-001', 'x', true, now(), now())", UUID.randomUUID(), org.getId()));
    }

    @Test
    void theSameCodeIsFineInAnotherOrganization() {
        seed();
        Organization other = organizations.saveAndFlush(new Organization("Other " + UUID.randomUUID()));
        Hotel same = hotels.saveAndFlush(new Hotel(other, "HTL-001", "Other Central"));
        assertEquals("HTL-001", same.getCode());
    }

    @Test
    void aHotelWithoutACodeIsRejected() {
        seed();
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "insert into hotels (id, organization_id, name, active, created_at, updated_at) "
                        + "values (?, ?, 'x', true, now(), now())", UUID.randomUUID(), org.getId()));
    }

    // ----- room types ----------------------------------------------------------------------------------------------

    @Test
    void roomTypeNamesAreUniquePerHotelIgnoringCaseButNotAcrossHotels() {
        seed();
        Hotel annex = hotels.saveAndFlush(new Hotel(org, "HTL-002", "Annex"));
        newType(annex, "Standard");   // same name in another hotel is fine

        assertThrows(DataIntegrityViolationException.class, () -> newType(hotel, "STANDARD"));
    }

    @Test
    void roomTypeGuestLimitOfZeroIsRejected() {
        seed();
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "insert into room_types (id, hotel_id, name, max_guests, created_at, updated_at) "
                        + "values (?, ?, 'Bad', 0, now(), now())", UUID.randomUUID(), hotel.getId()));
    }

    @Test
    void roomTypeGuestLimitOfFiftyOneIsRejected() {
        seed();
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "insert into room_types (id, hotel_id, name, max_guests, created_at, updated_at) "
                        + "values (?, ?, 'Bad', 51, now(), now())", UUID.randomUUID(), hotel.getId()));
    }

    @Test
    void amenitiesMustBeAJsonArray() {
        seed();
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "insert into room_types (id, hotel_id, name, max_guests, amenities, created_at, updated_at) "
                        + "values (?, ?, 'Bad', 2, '{\"a\":1}'::jsonb, now(), now())", UUID.randomUUID(), hotel.getId()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"single", "1BED", "_BED", "BED!", "BED NAME"})
    void bedTypesMustBeUpperCaseCodes(String bedType) {
        seed();
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "insert into room_type_beds (room_type_id, bed_type, quantity) values (?, ?, 1)", type.getId(), bedType));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 21})
    void bedQuantitiesMustBeBetweenOneAndTwenty(int quantity) {
        seed();
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "insert into room_type_beds (room_type_id, bed_type, quantity) values (?, 'KING', ?)", type.getId(), quantity));
    }

    // ----- rooms ------------------------------------------------------------------------------------------------------

    @Test
    void roomNumbersAreUniquePerHotelWhateverTheFloorOrCase() {
        seed();
        newRoom(hotel, type, "G1", "Ground Floor");

        assertThrows(DataIntegrityViolationException.class, () -> newRoom(hotel, type, "g1", "First Floor"));
    }

    @Test
    void theSameRoomNumberIsFineInAnotherHotel() {
        seed();
        Hotel annex = hotels.saveAndFlush(new Hotel(org, "HTL-002", "Annex"));
        RoomType annexType = newType(annex, "Standard");
        newRoom(hotel, type, "101", null);

        assertNotNull(newRoom(annex, annexType, "101", null));
    }

    @Test
    void aRoomCannotUseARoomTypeOfAnotherHotelThroughTheEntity() {
        seed();
        Hotel annex = hotels.saveAndFlush(new Hotel(org, "HTL-002", "Annex"));
        RoomType annexType = newType(annex, "Annex Standard");

        assertThrows(DataIntegrityViolationException.class, () -> newRoom(hotel, annexType, "101", null));
    }

    @Test
    void aRoomCannotUseARoomTypeOfAnotherHotelThroughPlainSql() {
        seed();
        Hotel annex = hotels.saveAndFlush(new Hotel(org, "HTL-002", "Annex"));
        RoomType annexType = newType(annex, "Annex Standard");

        assertThrows(DataIntegrityViolationException.class, () -> insertRoomRow(hotel.getId(), annexType.getId(), "101", null));
    }

    @Test
    void aRoomCannotBeMovedToAnotherHotelWhileKeepingItsRoomType() {
        seed();
        Hotel annex = hotels.saveAndFlush(new Hotel(org, "HTL-002", "Annex"));
        Room room = newRoom(hotel, type, "101", null);

        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "update rooms set hotel_id = ? where id = ?", annex.getId(), room.getId()));
    }

    @Test
    void aRoomTypeCannotBeMovedToAnotherHotelWhileRoomsUseIt() {
        seed();
        Hotel annex = hotels.saveAndFlush(new Hotel(org, "HTL-002", "Annex"));
        newRoom(hotel, type, "101", null);

        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "update room_types set hotel_id = ? where id = ?", annex.getId(), type.getId()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t", "\n", "\r\n", "\f", "\u000b", "\u00a0", "\u3000", " \t\n ", " 101", "101 ", "101\n", "\t101", "\u00a0101"})
    void blankOrUntrimmedRoomNumbersAreRejected(String roomNumber) {
        seed();
        assertThrows(DataIntegrityViolationException.class, () -> insertRoomRow(hotel.getId(), type.getId(), roomNumber, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t", "\n", "\u00a0", " Ground", "Ground ", "Ground\n", "\u3000"})
    void blankOrUntrimmedFloorsAreRejected(String floor) {
        seed();
        assertThrows(DataIntegrityViolationException.class, () -> insertRoomRow(hotel.getId(), type.getId(), "101", floor));
    }

    @Test
    void numbersAndFloorsWithInnerWhitespaceAreAccepted() {
        seed();
        insertRoomRow(hotel.getId(), type.getId(), "Suite 7", "Ground Floor");
        insertRoomRow(hotel.getId(), type.getId(), "A\tB", "Floor\ntwo");
        insertRoomRow(hotel.getId(), type.getId(), "7", null);
        assertEquals(3, rooms.countByHotelId(hotel.getId()));
    }

    @Test
    void anUnknownRoomStatusIsRejected() {
        seed();
        Room room = newRoom(hotel, type, "101", null);
        assertThrows(DataAccessException.class, () -> jdbc.update("update rooms set status = 'HAUNTED' where id = ?", room.getId()));
    }

    // ----- deletion behaviour of every foreign key -----------------------------------------------------------------------

    @Test
    void aHotelWithRoomTypesCannotBeDeleted() {
        seed();
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("delete from hotels where id = ?", hotel.getId()));
    }

    @Test
    void aRoomTypeWithRoomsCannotBeDeleted() {
        seed();
        newRoom(hotel, type, "101", null);
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("delete from room_types where id = ?", type.getId()));
    }

    @Test
    void aRoomTypeWithBedsCannotBeDeleted() {
        seed();
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("delete from room_types where id = ?", type.getId()));
    }

    @Test
    void aHotelWithRoomsAndAnOrganizationWithHotelsCannotBeDeleted() {
        seed();
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("delete from organizations where id = ?", org.getId()));
    }

    // ----- repository queries ---------------------------------------------------------------------------------------------

    @Test
    void roomNumberExistsChecksIgnoreCaseAndExcludeTheRoomItself() {
        seed();
        Room room = newRoom(hotel, type, "G1", null);

        assertTrue(rooms.existsByHotelAndRoomNumber(hotel.getId(), "g1"));
        assertFalse(rooms.existsByHotelAndRoomNumber(hotel.getId(), "G2"));
        assertFalse(rooms.existsByHotelAndRoomNumberExcluding(hotel.getId(), "g1", room.getId()));
        assertTrue(rooms.existsByHotelAndRoomNumberExcluding(hotel.getId(), "g1", UUID.randomUUID()));
        assertTrue(roomTypes.existsByHotelAndName(hotel.getId(), "STANDARD"));
        assertFalse(roomTypes.existsByHotelAndNameExcluding(hotel.getId(), "standard", type.getId()));
    }

    @Test
    void filtersFindRoomsByTypeFloorStatusAndActiveInsideTheHotelOnly() {
        seed();
        RoomType suite = newType(hotel, "Suite");
        newRoom(hotel, type, "G1", "Ground Floor");
        Room g2 = newRoom(hotel, suite, "G2", "ground floor");
        Room first = newRoom(hotel, type, "101", "First Floor");
        newRoom(hotel, type, "B1", null);
        first.changeStatusManually(RoomStatus.DIRTY);
        rooms.saveAndFlush(first);
        g2.changeActive(false);
        rooms.saveAndFlush(g2);
        Hotel annex = hotels.saveAndFlush(new Hotel(org, "HTL-002", "Annex"));
        newRoom(annex, newType(annex, "Standard"), "G1", "Ground Floor");
        entityManager.clear();

        Sort byNumber = Sort.by("roomNumber");
        assertEquals(List.of("101", "B1", "G1", "G2"), numbers(RoomSpecifications.matching(hotel.getId(), null, null, false, null, null), byNumber));
        assertEquals(List.of("G1", "G2"), numbers(RoomSpecifications.matching(hotel.getId(), null, "GROUND FLOOR", false, null, null), byNumber));
        assertEquals(List.of("B1"), numbers(RoomSpecifications.matching(hotel.getId(), null, null, true, null, null), byNumber));
        assertEquals(List.of("G2"), numbers(RoomSpecifications.matching(hotel.getId(), suite.getId(), null, false, null, null), byNumber));
        assertEquals(List.of("101"), numbers(RoomSpecifications.matching(hotel.getId(), null, null, false, RoomStatus.DIRTY, null), byNumber));
        assertEquals(List.of("G2"), numbers(RoomSpecifications.matching(hotel.getId(), null, null, false, null, false), byNumber));
        assertEquals(List.of("101", "B1", "G1"), numbers(RoomSpecifications.matching(hotel.getId(), null, null, false, null, true), byNumber));
    }

    private List<String> numbers(org.springframework.data.jpa.domain.Specification<Room> specification, Sort sort) {
        return rooms.findAll(specification, sort).stream().map(Room::getRoomNumber).toList();
    }

    @Test
    void countsByStatusAndByFloorCoverActiveRoomsOnlyAndGroupFloorsIgnoringCase() {
        seed();
        newRoom(hotel, type, "G1", "Ground Floor");
        newRoom(hotel, type, "G2", "ground floor");
        Room dirty = newRoom(hotel, type, "101", "First Floor");
        dirty.changeStatusManually(RoomStatus.DIRTY);
        rooms.saveAndFlush(dirty);
        Room retired = newRoom(hotel, type, "102", "First Floor");
        retired.changeActive(false);
        rooms.saveAndFlush(retired);
        newRoom(hotel, type, "B1", null);

        Map<RoomStatus, Long> byStatus = new java.util.EnumMap<>(RoomStatus.class);
        rooms.countActiveByStatus(hotel.getId()).forEach(count -> byStatus.put(count.getStatus(), count.getTotal()));
        assertEquals(3L, byStatus.get(RoomStatus.AVAILABLE));
        assertEquals(1L, byStatus.get(RoomStatus.DIRTY));

        Map<String, Long> byFloor = new java.util.HashMap<>();
        rooms.countActiveByFloor(hotel.getId()).forEach(count -> byFloor.put(String.valueOf(count.getFloorKey()), count.getTotal()));
        assertEquals(2L, byFloor.get("ground floor"));
        assertEquals(1L, byFloor.get("first floor"));
        assertEquals(1L, byFloor.get("null"));

        long active = rooms.countByHotel(hotel.getId()).stream().filter(count -> Boolean.TRUE.equals(count.getActive())).mapToLong(RoomRepository.HotelRoomCount::getTotal).sum();
        long inactive = rooms.countByHotel(hotel.getId()).stream().filter(count -> Boolean.FALSE.equals(count.getActive())).mapToLong(RoomRepository.HotelRoomCount::getTotal).sum();
        assertEquals(4L, active);
        assertEquals(1L, inactive);
        assertEquals(1, rooms.countByOrganization(org.getId()).stream().map(RoomRepository.HotelRoomCount::getHotelId).distinct().count());
        assertEquals(1L, roomTypes.countActiveByOrganization(org.getId()).getFirst().getTotal());
    }

    @Test
    void theOccupiedCheckAndTheHotelLockQueryWork() {
        seed();
        Room room = newRoom(hotel, type, "101", null);
        assertFalse(rooms.existsByHotelIdAndStatus(hotel.getId(), RoomStatus.OCCUPIED));

        room.changeStatusByWorkflow(RoomStatus.OCCUPIED);
        rooms.saveAndFlush(room);

        assertTrue(rooms.existsByHotelIdAndStatus(hotel.getId(), RoomStatus.OCCUPIED));
        assertTrue(hotels.findByIdAndOrganizationIdForUpdate(hotel.getId(), org.getId()).isPresent());
        assertFalse(hotels.findByIdAndOrganizationIdForUpdate(hotel.getId(), UUID.randomUUID()).isPresent());
    }
}
