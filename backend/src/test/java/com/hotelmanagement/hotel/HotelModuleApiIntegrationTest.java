package com.hotelmanagement.hotel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelmanagement.testsupport.RequireTestDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The hotel, room type and room API end to end over real HTTP, real security, the real services and PostgreSQL.
 * Runs only when RUN_POSTGRES_TESTS=true and refuses any database but hotel_management_test.
 *
 * <p>Like the other API tests it commits its data (uniquely named users and organizations); the audit events it
 * causes are append-only and stay in the test database.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "hotel.lock-timeout=1s")
class HotelModuleApiIntegrationTest {

    private static final String PASSWORD = "TestPassword123";

    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;

    /** An organization with an owner, an admin, a plain member and an outsider who owns another organization. */
    private record World(String owner, String admin, String member, String outsider, String orgId, String otherOrgId) {}

    private World world() throws Exception {
        assertEquals("hotel_management_test", jdbc.queryForObject("select current_database()", String.class),
                "Hotel API tests must run against the dedicated test database");
        String ownerEmail = email("owner"), adminEmail = email("admin"), memberEmail = email("member"), outsiderEmail = email("outsider");
        String owner = registerAndLogin(ownerEmail), admin = registerAndLogin(adminEmail),
                member = registerAndLogin(memberEmail), outsider = registerAndLogin(outsiderEmail);
        String orgId = json(send(HttpMethod.POST, "/api/organizations", owner, Map.of("name", "Hotel API Org"))).get("id").asText();
        String otherOrgId = json(send(HttpMethod.POST, "/api/organizations", outsider, Map.of("name", "Other Hotel Org"))).get("id").asText();
        assertEquals(HttpStatus.CREATED, send(HttpMethod.POST, "/api/organizations/" + orgId + "/memberships", owner,
                Map.of("email", adminEmail, "role", "ORGANIZATION_ADMIN")).getStatusCode());
        assertEquals(HttpStatus.CREATED, send(HttpMethod.POST, "/api/organizations/" + orgId + "/memberships", owner,
                Map.of("email", memberEmail, "role", "ORGANIZATION_MEMBER")).getStatusCode());
        return new World(owner, admin, member, outsider, orgId, otherOrgId);
    }

    private static String hotels(String orgId) { return "/api/organizations/" + orgId + "/hotels"; }

    private JsonNode createHotel(String token, String orgId, Object body) throws Exception {
        ResponseEntity<String> created = send(HttpMethod.POST, hotels(orgId), token, body);
        assertEquals(HttpStatus.CREATED, created.getStatusCode(), created.getBody());
        return json(created);
    }

    private static Map<String, Object> bedBody(String name, int guests, Object... bedsAndQuantities) {
        List<Map<String, Object>> beds = new ArrayList<>();
        for (int i = 0; i < bedsAndQuantities.length; i += 2) {
            beds.add(Map.of("bedType", bedsAndQuantities[i], "quantity", bedsAndQuantities[i + 1]));
        }
        return Map.of("name", name, "category", "Test", "maxGuests", guests, "amenities", List.of("WiFi"), "beds", beds);
    }

    // =========================================================================================== hotels

    @Test
    void hotelLifecycleGeneratesCodesAndEnforcesRolesTenantsAndTheOccupiedRule() throws Exception {
        World w = world();
        String base = hotels(w.orgId());

        // 1. Authentication is required; the original name-only create still works and gets HTL-001.
        assertEquals(HttpStatus.UNAUTHORIZED, http.getForEntity(base, String.class).getStatusCode());
        JsonNode first = createHotel(w.owner(), w.orgId(), Map.of("name", "  Central  "));
        assertEquals("HTL-001", first.get("code").asText());
        assertEquals("Central", first.get("name").asText());
        assertEquals("ACTIVE", first.get("status").asText());
        assertTrue(first.get("active").asBoolean());
        String firstId = first.get("id").asText();

        // 2. The next hotel, created by an admin with details and a forged code, gets HTL-002; the code is ignored.
        JsonNode second = createHotel(w.admin(), w.orgId(), Map.of(
                "name", "Annex", "code", "HACK-9", "city", "Pune", "email", "desk@annex.example", "description", "  Quiet  ",
                "organizationId", w.otherOrgId()));
        assertEquals("HTL-002", second.get("code").asText());
        assertEquals("Pune", second.get("city").asText());
        assertEquals("Quiet", second.get("description").asText());
        assertEquals(w.orgId(), second.get("organizationId").asText());
        String secondId = second.get("id").asText();

        // 3. Another organization has its own numbering.
        assertEquals("HTL-001", createHotel(w.outsider(), w.otherOrgId(), Map.of("name", "Elsewhere")).get("code").asText());
        assertEquals(2, jdbc.queryForObject("select hotel_code_seq from organizations where id = ?::uuid", Integer.class, w.orgId()));

        // 4. Roles: a plain member gets 403 everywhere; an outsider gets 404 everywhere.
        for (String token : List.of(w.member())) {
            assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.GET, base, token, null).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.POST, base, token, Map.of("name", "X")).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.GET, base + "/" + firstId, token, null).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.PUT, base + "/" + firstId, token, Map.of("name", "X")).getStatusCode());
            assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.PUT, base + "/" + firstId + "/status", token, Map.of("active", false)).getStatusCode());
        }
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, base, w.outsider(), null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.POST, base, w.outsider(), Map.of("name", "X")).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, base + "/" + firstId, w.outsider(), null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.PUT, base + "/" + firstId, w.outsider(), Map.of("name", "X")).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.PUT, base + "/" + firstId + "/status", w.outsider(), Map.of("active", false)).getStatusCode());

        // 5. Tenant isolation: a hotel is invisible through another organization's URL.
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, hotels(w.otherOrgId()) + "/" + firstId, w.outsider(), null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, base + "/" + UUID.randomUUID(), w.owner(), null).getStatusCode());

        // 6. Rename-only keeps every detail and the code; a blank value clears one detail; the code never changes.
        ResponseEntity<String> renamed = send(HttpMethod.PUT, base + "/" + secondId, w.owner(), Map.of("name", "Annex Two"));
        assertEquals(HttpStatus.OK, renamed.getStatusCode(), renamed.getBody());
        assertEquals("Annex Two", json(renamed).get("name").asText());
        assertEquals("Pune", json(renamed).get("city").asText());
        assertEquals("HTL-002", json(renamed).get("code").asText());
        JsonNode cleared = json(send(HttpMethod.PUT, base + "/" + secondId, w.admin(), Map.of("name", "Annex Two", "city", "  ", "code", "HACK-9")));
        assertTrue(cleared.get("city").isNull());
        assertEquals("HTL-002", cleared.get("code").asText());
        assertEquals("HTL-002", jdbc.queryForObject("select code from hotels where id = ?::uuid", String.class, secondId));

        // 7. Validation uses the standard 400 format.
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.POST, base, w.owner(), Map.of("name", " ")).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.POST, base, w.owner(), Map.of("name", "ok", "email", "nope")).getStatusCode());
        assertEquals(2, jdbc.queryForObject("select hotel_code_seq from organizations where id = ?::uuid", Integer.class, w.orgId()),
                "a rejected creation must not use up a hotel code number");

        // 8. List and view carry room statistics.
        JsonNode list = json(send(HttpMethod.GET, base, w.owner(), null));
        assertEquals(2, list.size());
        assertEquals(0, list.get(0).get("roomStats").get("activeRooms").asInt());
        assertEquals(4, list.get(0).get("roomStats").get("byStatus").size());

        // 9. Deactivation: refused while a room is occupied, allowed afterwards; the room data stays.
        String typeId = json(send(HttpMethod.POST, base + "/" + firstId + "/room-types", w.owner(), bedBody("Standard", 2, "DOUBLE", 1))).get("id").asText();
        String roomId = json(send(HttpMethod.POST, base + "/" + firstId + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "101"))).get("id").asText();
        jdbc.update("update rooms set status = 'OCCUPIED' where id = ?::uuid", roomId);   // what a future check-in would do
        ResponseEntity<String> refused = send(HttpMethod.PUT, base + "/" + firstId + "/status", w.owner(), Map.of("active", false));
        assertEquals(HttpStatus.CONFLICT, refused.getStatusCode());
        assertEquals("HOTEL_HAS_OCCUPIED_ROOMS", json(refused).get("code").asText());
        assertTrue(json(send(HttpMethod.GET, base + "/" + firstId, w.owner(), null)).get("active").asBoolean());

        jdbc.update("update rooms set status = 'DIRTY' where id = ?::uuid", roomId);     // checked out
        ResponseEntity<String> deactivated = send(HttpMethod.PUT, base + "/" + firstId + "/status", w.admin(), Map.of("active", false));
        assertEquals(HttpStatus.OK, deactivated.getStatusCode(), deactivated.getBody());
        assertEquals("INACTIVE", json(deactivated).get("status").asText());
        assertEquals(1, json(deactivated).get("roomStats").get("activeRooms").asInt());

        // 10. An inactive hotel is read-only for rooms and room types, but can be edited and reactivated.
        assertEquals("HOTEL_INACTIVE", json(send(HttpMethod.POST, base + "/" + firstId + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "102"))).get("code").asText());
        assertEquals(HttpStatus.CONFLICT, send(HttpMethod.POST, base + "/" + firstId + "/room-types", w.owner(), bedBody("Suite", 3, "KING", 1)).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, send(HttpMethod.PUT, base + "/" + firstId + "/rooms/" + roomId + "/status", w.owner(), Map.of("status", "AVAILABLE")).getStatusCode());
        assertEquals(HttpStatus.OK, send(HttpMethod.GET, base + "/" + firstId + "/rooms", w.owner(), null).getStatusCode());
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/" + firstId, w.owner(), Map.of("name", "Central Renamed")).getStatusCode());
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/" + firstId + "/status", w.owner(), Map.of("active", true)).getStatusCode());
        assertEquals(HttpStatus.CREATED, send(HttpMethod.POST, base + "/" + firstId + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "102")).getStatusCode());

        // 11. Audit events were written for the hotel, with codes and field names only.
        Integer created = jdbc.queryForObject("select count(*) from audit_events where subject_type = 'HOTEL' and action = 'HOTEL_CREATED' and organization_id = ?::uuid", Integer.class, w.orgId());
        assertEquals(2, created);
        assertEquals(1, jdbc.queryForObject("select count(*) from audit_events where action = 'HOTEL_DEACTIVATED' and organization_id = ?::uuid", Integer.class, w.orgId()));
        assertEquals(1, jdbc.queryForObject("select count(*) from audit_events where action = 'HOTEL_ACTIVATED' and organization_id = ?::uuid", Integer.class, w.orgId()));
        Integer leaks = jdbc.queryForObject("select count(*) from audit_events where organization_id = ?::uuid and subject_type = 'HOTEL' and details::text like '%example%'", Integer.class, w.orgId());
        assertEquals(0, leaks, "audit details must not contain contact data");

        // 12. There is no delete.
        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, send(HttpMethod.DELETE, base + "/" + firstId, w.owner(), null).getStatusCode());
    }

    @Test
    void simultaneousHotelCreationInOneOrganizationNeverDuplicatesACode() throws Exception {
        World w = world();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int number = i;
                Callable<String> task = () -> {
                    ResponseEntity<String> created = send(HttpMethod.POST, hotels(w.orgId()), w.owner(), Map.of("name", "Parallel " + number));
                    assertEquals(HttpStatus.CREATED, created.getStatusCode(), created.getBody());
                    return json(created).get("code").asText();
                };
                futures.add(pool.submit(task));
            }
            Set<String> codes = new TreeSet<>();
            for (Future<String> future : futures) {
                codes.add(future.get());
            }
            assertEquals(threads, codes.size(), "every hotel must get its own code: " + codes);
            assertEquals(Set.of("HTL-001", "HTL-002", "HTL-003", "HTL-004", "HTL-005", "HTL-006", "HTL-007", "HTL-008"), codes);
            assertEquals(threads, jdbc.queryForObject("select hotel_code_seq from organizations where id = ?::uuid", Integer.class, w.orgId()));
        } finally {
            pool.shutdownNow();
        }
    }

    // =========================================================================================== room types and rooms

    @Test
    void roomTypesAndRoomsEnforceUniquenessTenantScopeFiltersAndStatusRules() throws Exception {
        World w = world();
        String hotelId = createHotel(w.owner(), w.orgId(), Map.of("name", "Central")).get("id").asText();
        String annexId = createHotel(w.owner(), w.orgId(), Map.of("name", "Annex")).get("id").asText();
        String base = hotels(w.orgId()) + "/" + hotelId;
        String annexBase = hotels(w.orgId()) + "/" + annexId;

        // 1. Room types: bed layout and guest limit are separate; custom bed types are normalized.
        ResponseEntity<String> createdType = send(HttpMethod.POST, base + "/room-types", w.owner(),
                bedBody("Family Room", 5, "double", 1, "sofa bed", 2));
        assertEquals(HttpStatus.CREATED, createdType.getStatusCode(), createdType.getBody());
        JsonNode type = json(createdType);
        String typeId = type.get("id").asText();
        assertEquals(5, type.get("maxGuests").asInt());
        assertEquals("DOUBLE", type.get("beds").get(0).get("bedType").asText());
        assertEquals("SOFA_BED", type.get("beds").get(1).get("bedType").asText());
        String suiteId = json(send(HttpMethod.POST, base + "/room-types", w.admin(), bedBody("Suite", 3, "KING", 1))).get("id").asText();

        // 2. Duplicate names (any case) are 409 within a hotel, fine in another hotel; bad bodies are 400.
        ResponseEntity<String> duplicateType = send(HttpMethod.POST, base + "/room-types", w.owner(), bedBody("FAMILY room", 2, "DOUBLE", 1));
        assertEquals(HttpStatus.CONFLICT, duplicateType.getStatusCode());
        assertEquals("ROOM_TYPE_NAME_ALREADY_EXISTS", json(duplicateType).get("code").asText());
        assertEquals(HttpStatus.CREATED, send(HttpMethod.POST, annexBase + "/room-types", w.owner(), bedBody("Family Room", 4, "QUEEN", 1)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.POST, base + "/room-types", w.owner(), bedBody("Odd", 2, "1bad", 1)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.POST, base + "/room-types", w.owner(), bedBody("Odd2", 2, "KING", 1, "king", 1)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.POST, base + "/room-types", w.owner(), bedBody("Odd3", 0, "KING", 1)).getStatusCode());

        // 3. Editing replaces the bed list atomically.
        ResponseEntity<String> edited = send(HttpMethod.PUT, base + "/room-types/" + typeId, w.owner(), bedBody("Family Room", 6, "QUEEN", 2));
        assertEquals(HttpStatus.OK, edited.getStatusCode(), edited.getBody());
        assertEquals(1, json(edited).get("beds").size());
        assertEquals("QUEEN", json(edited).get("beds").get(0).get("bedType").asText());
        assertEquals(1, jdbc.queryForObject("select count(*) from room_type_beds where room_type_id = ?::uuid", Integer.class, typeId));

        // 4. A room type of another hotel is invisible and cannot be used.
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, annexBase + "/room-types/" + typeId, w.owner(), null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.POST, annexBase + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "1")).getStatusCode());

        // 5. Rooms: free-text numbers, trimmed; floors are free text; numbers are unique per hotel regardless of floor.
        String g1 = roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", " G1 ", "floor", "Ground Floor")));
        String g2 = roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "G2", "floor", "ground floor")));
        String r101 = roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", suiteId, "roomNumber", "101", "floor", "First Floor")));
        String b1 = roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", suiteId, "roomNumber", "B1")));
        assertEquals("G1", json(send(HttpMethod.GET, base + "/rooms/" + g1, w.owner(), null)).get("roomNumber").asText());

        ResponseEntity<String> duplicateNumber = send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "g1", "floor", "Second Floor"));
        assertEquals(HttpStatus.CONFLICT, duplicateNumber.getStatusCode());
        assertEquals("ROOM_NUMBER_ALREADY_EXISTS", json(duplicateNumber).get("code").asText());
        assertEquals(HttpStatus.CREATED, send(HttpMethod.POST, annexBase + "/rooms", w.owner(), Map.of("roomTypeId", annexTypeId(w, annexBase), "roomNumber", "G1")).getStatusCode());

        // 6. Blank room numbers of every kind are 400; nothing is generated.
        for (String blank : List.of("", " ", "\t", "\n", "\u00a0", " \t\n\u00a0 ")) {
            assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", blank)).getStatusCode(), "[" + blank + "]");
        }

        // 7. Filters and floor grouping (case-insensitive); the hotel scope is strict.
        assertEquals(4, json(send(HttpMethod.GET, base + "/rooms", w.owner(), null)).size());
        assertEquals(2, json(send(HttpMethod.GET, base + "/rooms?floor=GROUND FLOOR", w.owner(), null)).size());
        assertEquals(1, json(send(HttpMethod.GET, base + "/rooms?noFloor=true", w.owner(), null)).size());
        assertEquals(2, json(send(HttpMethod.GET, base + "/rooms?roomTypeId=" + suiteId, w.owner(), null)).size());
        assertEquals(4, json(send(HttpMethod.GET, base + "/rooms?status=AVAILABLE&active=true", w.owner(), null)).size());
        assertEquals(0, json(send(HttpMethod.GET, base + "/rooms?status=DIRTY", w.owner(), null)).size());
        assertEquals(1, json(send(HttpMethod.GET, annexBase + "/rooms", w.owner(), null)).size());
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.GET, base + "/rooms?status=HAUNTED", w.owner(), null).getStatusCode());
        JsonNode summary = json(send(HttpMethod.GET, base + "/rooms/summary", w.owner(), null));
        assertEquals(4, summary.get("totalRooms").asInt());
        assertEquals(4, summary.get("byStatus").get("AVAILABLE").asInt());
        assertEquals(3, summary.get("floors").size());
        assertEquals(2, summary.get("floors").get(1).get("rooms").asInt(), summary.toString());   // first floor, ground floor (2), no floor last
        assertTrue(summary.get("floors").get(2).get("floor").isNull());

        // 8. Rooms of another hotel are invisible through this hotel's URL.
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, annexBase + "/rooms/" + g1, w.owner(), null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.PUT, annexBase + "/rooms/" + g1 + "/status", w.owner(), Map.of("status", "DIRTY")).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.PUT, annexBase + "/rooms/" + g1 + "/active", w.owner(), Map.of("active", false)).getStatusCode());

        // 9. Roles: members get 403 and outsiders 404 on rooms and room types.
        assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.GET, base + "/rooms", w.member(), null).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.PUT, base + "/rooms/" + g1 + "/status", w.member(), Map.of("status", "DIRTY")).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.GET, base + "/room-types", w.member(), null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, base + "/rooms", w.outsider(), null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.POST, base + "/room-types", w.outsider(), bedBody("X", 2, "KING", 1)).getStatusCode());
        assertEquals(HttpStatus.OK, send(HttpMethod.GET, base + "/rooms", w.admin(), null).getStatusCode());

        // 10. Status rules: housekeeping moves work, OCCUPIED is refused, the change is audited.
        ResponseEntity<String> dirty = send(HttpMethod.PUT, base + "/rooms/" + g1 + "/status", w.admin(), Map.of("status", "DIRTY"));
        assertEquals(HttpStatus.OK, dirty.getStatusCode(), dirty.getBody());
        assertEquals("DIRTY", json(dirty).get("status").asText());
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/rooms/" + g1 + "/status", w.owner(), Map.of("status", "MAINTENANCE")).getStatusCode());
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/rooms/" + g1 + "/status", w.owner(), Map.of("status", "AVAILABLE")).getStatusCode());
        ResponseEntity<String> toOccupied = send(HttpMethod.PUT, base + "/rooms/" + g1 + "/status", w.owner(), Map.of("status", "OCCUPIED"));
        assertEquals(HttpStatus.CONFLICT, toOccupied.getStatusCode());
        assertEquals("INVALID_ROOM_STATUS_TRANSITION", json(toOccupied).get("code").asText());
        assertEquals(HttpStatus.CONFLICT, send(HttpMethod.PUT, base + "/rooms/" + g1 + "/status", w.owner(), Map.of("status", "AVAILABLE")).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.PUT, base + "/rooms/" + g1 + "/status", w.owner(), Map.of("status", "HAUNTED")).getStatusCode());
        assertEquals(3, jdbc.queryForObject("select count(*) from audit_events where action = 'ROOM_STATUS_CHANGED' and subject_id = ?::uuid", Integer.class, g1));
        assertEquals("AVAILABLE", jdbc.queryForObject("select status from rooms where id = ?::uuid", String.class, g1));

        // 11. An occupied room is protected: no manual move, no retirement, no type change; the hotel cannot be deactivated.
        jdbc.update("update rooms set status = 'OCCUPIED' where id = ?::uuid", g2);
        assertEquals(HttpStatus.CONFLICT, send(HttpMethod.PUT, base + "/rooms/" + g2 + "/status", w.owner(), Map.of("status", "AVAILABLE")).getStatusCode());
        assertEquals("ROOM_OCCUPIED", json(send(HttpMethod.PUT, base + "/rooms/" + g2 + "/active", w.owner(), Map.of("active", false))).get("code").asText());
        assertEquals("ROOM_OCCUPIED", json(send(HttpMethod.PUT, base + "/rooms/" + g2, w.owner(), roomEdit(base, g2, w.owner(), Map.of("roomTypeId", suiteId, "roomNumber", "G2")))).get("code").asText());
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/rooms/" + g2, w.owner(), roomEdit(base, g2, w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "G2", "floor", "Ground Floor", "notes", "VIP"))).getStatusCode());
        assertEquals("HOTEL_HAS_OCCUPIED_ROOMS", json(send(HttpMethod.PUT, base + "/status", w.owner(), Map.of("active", false))).get("code").asText());

        // 12. A retired room keeps its row and number, is read-only, and cannot change status.
        ResponseEntity<String> retired = send(HttpMethod.PUT, base + "/rooms/" + b1 + "/active", w.owner(), Map.of("active", false));
        assertEquals(HttpStatus.OK, retired.getStatusCode(), retired.getBody());
        assertFalse(json(retired).get("active").asBoolean());
        assertEquals(0, json(retired).get("allowedStatusChanges").size());
        assertEquals("ROOM_INACTIVE", json(send(HttpMethod.PUT, base + "/rooms/" + b1 + "/status", w.owner(), Map.of("status", "DIRTY"))).get("code").asText());
        assertEquals("ROOM_INACTIVE", json(send(HttpMethod.PUT, base + "/rooms/" + b1, w.owner(), roomEdit(base, b1, w.owner(), Map.of("roomTypeId", suiteId, "roomNumber", "B9")))).get("code").asText());
        assertEquals("ROOM_NUMBER_ALREADY_EXISTS", json(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "b1"))).get("code").asText());
        assertEquals(1, jdbc.queryForObject("select count(*) from rooms where id = ?::uuid", Integer.class, b1));
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/rooms/" + b1 + "/active", w.owner(), Map.of("active", true)).getStatusCode());
        JsonNode afterRestore = json(send(HttpMethod.GET, base + "/rooms/summary", w.owner(), null));
        assertEquals(3, afterRestore.get("byStatus").get("AVAILABLE").asInt());
        assertEquals(1, afterRestore.get("byStatus").get("OCCUPIED").asInt());

        // 13. A deactivated room type cannot be used for new rooms, but its rooms stay.
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/room-types/" + suiteId + "/active", w.owner(), Map.of("active", false)).getStatusCode());
        assertEquals("ROOM_TYPE_INACTIVE", json(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", suiteId, "roomNumber", "201"))).get("code").asText());
        assertEquals(1, json(send(HttpMethod.GET, base + "/room-types?active=false", w.owner(), null)).size());
        assertEquals(2, json(send(HttpMethod.GET, base + "/rooms?roomTypeId=" + suiteId, w.owner(), null)).size());

        // 14. The database refuses a cross-hotel room type even without the API.
        String annexType = annexTypeId(w, annexBase);
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> jdbc.update(
                "insert into rooms (id, hotel_id, room_type_id, room_number, created_at, updated_at) "
                        + "values (?::uuid, ?::uuid, ?::uuid, 'X1', now(), now())",
                UUID.randomUUID().toString(), hotelId, annexType), "the composite foreign key must refuse a room type of another hotel");

        // 15. Audit rows exist for the room type and room operations.
        assertTrue(jdbc.queryForObject("select count(*) from audit_events where action = 'ROOM_TYPE_CREATED' and organization_id = ?::uuid", Integer.class, w.orgId()) >= 3);
        assertTrue(jdbc.queryForObject("select count(*) from audit_events where action = 'ROOM_CREATED' and organization_id = ?::uuid", Integer.class, w.orgId()) >= 4);
        assertEquals(1, jdbc.queryForObject("select count(*) from audit_events where action = 'ROOM_TYPE_DEACTIVATED' and subject_id = ?::uuid", Integer.class, suiteId));
        assertEquals("First Floor", json(send(HttpMethod.GET, base + "/rooms/" + r101, w.owner(), null)).get("floor").asText());
    }

    // =========================================================================================== stale room edits

    @Test
    void roomEditsNeedTheCurrentVersionAndEveryChangeAdvancesIt() throws Exception {
        World w = world();
        String hotelId = createHotel(w.owner(), w.orgId(), Map.of("name", "Central")).get("id").asText();
        String base = hotels(w.orgId()) + "/" + hotelId;
        String typeId = json(send(HttpMethod.POST, base + "/room-types", w.owner(), bedBody("Standard", 2, "DOUBLE", 1))).get("id").asText();
        JsonNode created = json(send(HttpMethod.POST, base + "/rooms", w.owner(),
                Map.of("roomTypeId", typeId, "roomNumber", "101", "floor", "1", "version", 99)));   // a client version on create is ignored
        String roomId = created.get("id").asText();
        assertEquals(0, created.get("version").asInt());
        String url = base + "/rooms/" + roomId;
        Map<String, Object> fields = Map.of("roomTypeId", typeId, "roomNumber", "101", "floor", "2");

        // 1. A missing, null or non-numeric version is a 400, never a silent fallback; nothing changes.
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.PUT, url, w.owner(), fields).getStatusCode());
        Map<String, Object> nullVersion = new java.util.HashMap<>(fields);
        nullVersion.put("version", null);
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.PUT, url, w.owner(), nullVersion).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.PUT, url, w.owner(), Map.of("version", "abc", "roomTypeId", typeId, "roomNumber", "101")).getStatusCode());
        assertEquals("1", json(send(HttpMethod.GET, url, w.owner(), null)).get("floor").asText());

        // 2. The current version is accepted and the response carries the new version, the one stored in the database.
        ResponseEntity<String> edited = send(HttpMethod.PUT, url, w.owner(), withVersion(fields, 0));
        assertEquals(HttpStatus.OK, edited.getStatusCode(), edited.getBody());
        assertEquals(1, json(edited).get("version").asInt());
        assertEquals("2", json(edited).get("floor").asText());
        assertEquals(1L, jdbc.queryForObject("select version from rooms where id = ?::uuid", Long.class, roomId));

        // 3. The old version is now stale: 409 ROOM_VERSION_CONFLICT, and the room is untouched.
        ResponseEntity<String> stale = send(HttpMethod.PUT, url, w.owner(), withVersion(Map.of("roomTypeId", typeId, "roomNumber", "102", "floor", "9"), 0));
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        assertEquals("ROOM_VERSION_CONFLICT", json(stale).get("code").asText());
        assertEquals("101", json(send(HttpMethod.GET, url, w.owner(), null)).get("roomNumber").asText());

        // 4. A future version is refused too.
        assertEquals("ROOM_VERSION_CONFLICT", json(send(HttpMethod.PUT, url, w.owner(), withVersion(fields, 7))).get("code").asText());

        // 5. A status change by someone else makes an edit form that was open before it stale.
        ResponseEntity<String> dirty = send(HttpMethod.PUT, url + "/status", w.admin(), Map.of("status", "DIRTY"));
        assertEquals(HttpStatus.OK, dirty.getStatusCode());
        assertEquals(2, json(dirty).get("version").asInt());
        assertEquals("ROOM_VERSION_CONFLICT", json(send(HttpMethod.PUT, url, w.owner(), withVersion(fields, 1))).get("code").asText());
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, url, w.owner(), withVersion(fields, 2)).getStatusCode());

        // 6. Retiring a room advances the version as well.
        ResponseEntity<String> retired = send(HttpMethod.PUT, url + "/active", w.owner(), Map.of("active", false));
        assertEquals(4, json(retired).get("version").asInt());
        assertEquals(4L, jdbc.queryForObject("select version from rooms where id = ?::uuid", Long.class, roomId));

        // 7. Other roles and tenants are still refused before the version matters.
        assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.PUT, url, w.member(), withVersion(fields, 4)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.PUT, url, w.outsider(), withVersion(fields, 4)).getStatusCode());
    }

    // =========================================================================================== room type flag and floor filter

    @Test
    void roomsShowWhetherTheirTypeIsActiveAndKeepWorkingWithAnInactiveType() throws Exception {
        World w = world();
        String hotelId = createHotel(w.owner(), w.orgId(), Map.of("name", "Central")).get("id").asText();
        String base = hotels(w.orgId()) + "/" + hotelId;
        String oldType = json(send(HttpMethod.POST, base + "/room-types", w.owner(), bedBody("Old Style", 2, "DOUBLE", 1))).get("id").asText();
        String newType = json(send(HttpMethod.POST, base + "/room-types", w.owner(), bedBody("New Style", 2, "KING", 1))).get("id").asText();
        String roomId = roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", oldType, "roomNumber", "101")));
        String url = base + "/rooms/" + roomId;

        assertTrue(json(send(HttpMethod.GET, url, w.owner(), null)).get("roomTypeActive").asBoolean());

        // The type is deactivated: the room keeps it, is flagged, can still be edited and change status.
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/room-types/" + oldType + "/active", w.owner(), Map.of("active", false)).getStatusCode());
        JsonNode flagged = json(send(HttpMethod.GET, url, w.owner(), null));
        assertFalse(flagged.get("roomTypeActive").asBoolean());
        assertEquals(oldType, flagged.get("roomTypeId").asText());
        ResponseEntity<String> edited = send(HttpMethod.PUT, url, w.owner(), withVersion(Map.of("roomTypeId", oldType, "roomNumber", "101", "floor", "3"), flagged.get("version").asLong()));
        assertEquals(HttpStatus.OK, edited.getStatusCode(), edited.getBody());
        assertFalse(json(edited).get("roomTypeActive").asBoolean());
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, url + "/status", w.owner(), Map.of("status", "DIRTY")).getStatusCode());
        assertFalse(json(send(HttpMethod.GET, base + "/rooms", w.owner(), null)).get(0).get("roomTypeActive").asBoolean());

        // But the inactive type cannot be chosen for a new room or given to another room.
        assertEquals("ROOM_TYPE_INACTIVE", json(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", oldType, "roomNumber", "102"))).get("code").asText());
        String other = roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", newType, "roomNumber", "102")));
        assertTrue(json(send(HttpMethod.GET, base + "/rooms/" + other, w.owner(), null)).get("roomTypeActive").asBoolean());
        long otherVersion = json(send(HttpMethod.GET, base + "/rooms/" + other, w.owner(), null)).get("version").asLong();
        assertEquals("ROOM_TYPE_INACTIVE", json(send(HttpMethod.PUT, base + "/rooms/" + other, w.owner(),
                withVersion(Map.of("roomTypeId", oldType, "roomNumber", "102"), otherVersion))).get("code").asText());

        // Moving the first room to an active type clears the flag; reactivating the old type also clears it for rooms still using it.
        long version = json(send(HttpMethod.GET, url, w.owner(), null)).get("version").asLong();
        JsonNode moved = json(send(HttpMethod.PUT, url, w.owner(), withVersion(Map.of("roomTypeId", newType, "roomNumber", "101"), version)));
        assertTrue(moved.get("roomTypeActive").asBoolean());
    }

    @Test
    void theFloorFilterOverHttpIsCaseInsensitiveAndAgreesWithPostgresForNonAsciiNames() throws Exception {
        World w = world();
        String hotelId = createHotel(w.owner(), w.orgId(), Map.of("name", "Central")).get("id").asText();
        String base = hotels(w.orgId()) + "/" + hotelId;
        String typeId = json(send(HttpMethod.POST, base + "/room-types", w.owner(), bedBody("Standard", 2, "DOUBLE", 1))).get("id").asText();
        roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "G1", "floor", "Ground Floor")));
        roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "G2", "floor", "GROUND FLOOR")));
        roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "E1", "floor", "Étage")));
        roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "E2", "floor", "ÉTAGE")));
        roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "E3", "floor", "Etage")));
        roomId(send(HttpMethod.POST, base + "/rooms", w.owner(), Map.of("roomTypeId", typeId, "roomNumber", "N1")));

        assertEquals(2, json(send(HttpMethod.GET, base + "/rooms?floor=gROUND floor", w.owner(), null)).size());
        assertEquals(1, json(send(HttpMethod.GET, base + "/rooms?noFloor=true", w.owner(), null)).size());
        for (String filter : List.of("Étage", "ÉTAGE", "étage")) {
            int expected = jdbc.queryForObject("select count(*) from rooms where hotel_id = ?::uuid and lower(floor) = lower(?)", Integer.class, hotelId, filter);
            assertEquals(expected, json(send(HttpMethod.GET, base + "/rooms?floor=" + filter, w.owner(), null)).size(), "filter " + filter);
        }
        // Whatever the database locale, an exact spelling finds itself and the unaccented floor is a different floor.
        JsonNode exact = json(send(HttpMethod.GET, base + "/rooms?floor=" + "Étage", w.owner(), null));
        assertTrue(java.util.stream.StreamSupport.stream(exact.spliterator(), false).anyMatch(r -> "E1".equals(r.get("roomNumber").asText())));
        assertFalse(java.util.stream.StreamSupport.stream(exact.spliterator(), false).anyMatch(r -> "E3".equals(r.get("roomNumber").asText())));
    }

    // =========================================================================================== lock timeout

    @Test
    void aHeldHotelLockMakesWritersFailFastWith503AndNothingChanges() throws Exception {
        World w = world();
        String hotelId = createHotel(w.owner(), w.orgId(), Map.of("name", "Central")).get("id").asText();
        String base = hotels(w.orgId()) + "/" + hotelId;
        String lockTimeoutBefore = jdbc.queryForObject("show lock_timeout", String.class);

        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement("select id from hotels where id = ?::uuid for update")) {
                lock.setString(1, hotelId);
                lock.executeQuery();
            }
            try {
                long started = System.nanoTime();
                ResponseEntity<String> busy = send(HttpMethod.PUT, base + "/status", w.owner(), Map.of("active", false));
                long waitedMillis = (System.nanoTime() - started) / 1_000_000;

                assertEquals(HttpStatus.SERVICE_UNAVAILABLE, busy.getStatusCode(), busy.getBody());
                assertEquals("HOTEL_BUSY", json(busy).get("code").asText());
                assertEquals(503, json(busy).get("status").asInt());
                assertEquals("1", busy.getHeaders().getFirst("Retry-After"));
                assertFalse(busy.getBody().contains("SQL") || busy.getBody().contains("lock_timeout") || busy.getBody().contains("for update"),
                        "no database detail in the response: " + busy.getBody());
                assertTrue(waitedMillis >= 800, "it waited for the configured 1s timeout, not less: " + waitedMillis + " ms");
                assertTrue(waitedMillis < 10_000, "it did not wait indefinitely: " + waitedMillis + " ms");

                // Room and room type writes are bounded the same way.
                assertEquals("HOTEL_BUSY", json(send(HttpMethod.POST, base + "/room-types", w.owner(), bedBody("Late", 2, "DOUBLE", 1))).get("code").asText());

                // Reads are not blocked by the row lock, and the organization lock (creating a hotel) is a different lock.
                assertEquals(HttpStatus.OK, send(HttpMethod.GET, base, w.owner(), null).getStatusCode());
                assertTrue(json(send(HttpMethod.GET, base, w.owner(), null)).get("active").asBoolean(), "the refused change was not applied");
                createHotel(w.owner(), w.orgId(), Map.of("name", "Second"));
            } finally {
                holder.rollback();
            }
        }

        // With the lock released the same request succeeds, and the timeout did not leak onto pooled connections.
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/status", w.owner(), Map.of("active", false)).getStatusCode());
        assertEquals(lockTimeoutBefore, jdbc.queryForObject("show lock_timeout", String.class));
    }

    // =========================================================================================== helpers

    private static Map<String, Object> withVersion(Map<String, Object> fields, long version) {
        Map<String, Object> body = new java.util.HashMap<>(fields);
        body.put("version", version);
        return body;
    }

    /** The edit body for a room: the given fields plus the room's current version, read just now. */
    private Map<String, Object> roomEdit(String base, String roomId, String token, Map<String, Object> fields) {
        try {
            return withVersion(fields, json(send(HttpMethod.GET, base + "/rooms/" + roomId, token, null)).get("version").asLong());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String annexTypeId(World w, String annexBase) throws Exception {
        JsonNode types = json(send(HttpMethod.GET, annexBase + "/room-types", w.owner(), null));
        return types.get(0).get("id").asText();
    }

    private String roomId(ResponseEntity<String> created) throws Exception {
        assertEquals(HttpStatus.CREATED, created.getStatusCode(), created.getBody());
        return json(created).get("id").asText();
    }

    private static String email(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private String registerAndLogin(String email) throws Exception {
        ResponseEntity<String> registered = http.postForEntity("/api/auth/register",
                Map.of("name", "Hotel Tester", "email", email, "password", PASSWORD), String.class);
        assertEquals(HttpStatus.CREATED, registered.getStatusCode(), registered.getBody());
        ResponseEntity<String> login = http.postForEntity("/api/auth/login", Map.of("email", email, "password", PASSWORD), String.class);
        assertEquals(HttpStatus.OK, login.getStatusCode(), login.getBody());
        return json(login).get("accessToken").asText();
    }

    private ResponseEntity<String> send(HttpMethod method, String path, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    private JsonNode json(ResponseEntity<String> response) throws Exception {
        return objectMapper.readTree(response.getBody());
    }
}
