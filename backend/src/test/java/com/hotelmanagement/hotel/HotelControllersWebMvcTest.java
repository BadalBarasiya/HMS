package com.hotelmanagement.hotel;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hotelmanagement.auth.JwtService;
import com.hotelmanagement.auth.RestAuthenticationEntryPoint;
import com.hotelmanagement.config.SecurityConfig;
import com.hotelmanagement.organization.Organization;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

/**
 * The hotel, room type and room endpoints through the real security configuration and exception advices, with the
 * services mocked (their rules are tested in the service tests and against PostgreSQL). Checks routing, that the
 * signed-in user is the only actor, request validation, the JSON shape and every error mapping.
 */
@WebMvcTest(controllers = {HotelController.class, RoomTypeController.class, RoomController.class})
@Import({SecurityConfig.class, RestAuthenticationEntryPoint.class})
class HotelControllersWebMvcTest {

    private static final String BEARER = "Bearer good-token";

    @Autowired MockMvc mockMvc;

    @MockitoBean JwtService jwtService;
    @MockitoBean UserRepository userRepository;
    @MockitoBean HotelService hotelService;
    @MockitoBean RoomTypeService roomTypeService;
    @MockitoBean RoomService roomService;

    private User user;
    private final UUID orgId = UUID.randomUUID();
    private final UUID hotelId = UUID.randomUUID();
    private final UUID roomTypeId = UUID.randomUUID();
    private final UUID roomId = UUID.randomUUID();

    @BeforeEach
    void signIn() {
        user = new User("Olive Owner", "olive@example.com", "placeholder-hash");
        when(jwtService.isTokenValid("good-token")).thenReturn(true);
        when(jwtService.extractUserId("good-token")).thenReturn(user.getId());
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
    }

    private MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", BEARER).contentType(MediaType.APPLICATION_JSON);
    }

    private String hotels() { return "/api/organizations/" + orgId + "/hotels"; }
    private String hotel() { return hotels() + "/" + hotelId; }
    private String types() { return hotel() + "/room-types"; }
    private String rooms() { return hotel() + "/rooms"; }

    private Hotel sampleHotel() {
        Hotel hotel = new Hotel(new Organization("Acme"), "HTL-001", "Central");
        hotel.changeDetails("Quiet", "1 Main St", "Pune", null, "India", null, null, null);
        return hotel;
    }

    private Room sampleRoom() {
        Hotel hotel = sampleHotel();
        RoomType type = new RoomType(hotel, "Standard");
        type.define("Standard", null, null, 2, List.of(), Map.of("DOUBLE", 1));
        return new Room(hotel, type, "G1", "Ground Floor", null);
    }

    // ================================================================================ authentication

    @Test
    void everyEndpointRequiresAuthentication() throws Exception {
        String json = "{\"name\":\"x\"}";
        mockMvc.perform(get(hotels())).andExpect(status().isUnauthorized());
        mockMvc.perform(post(hotels()).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(hotel())).andExpect(status().isUnauthorized());
        mockMvc.perform(put(hotel()).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(hotel() + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(types())).andExpect(status().isUnauthorized());
        mockMvc.perform(post(types()).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(types() + "/" + roomTypeId + "/active").contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(rooms())).andExpect(status().isUnauthorized());
        mockMvc.perform(get(rooms() + "/summary")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(rooms()).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(rooms() + "/" + roomId + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DIRTY\"}")).andExpect(status().isUnauthorized());
        verifyNoInteractions(hotelService, roomTypeService, roomService);
    }

    // ================================================================================ hotels

    @Test
    void createReturns201WithTheGeneratedCodeAndPassesTheSignedInUserAndPathOrganization() throws Exception {
        when(hotelService.create(any(), any(), any(CreateHotelRequest.class))).thenReturn(HotelView.from(sampleHotel()));

        mockMvc.perform(authed(post(hotels())).content("{\"name\":\"Central\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("HTL-001"))
                .andExpect(jsonPath("$.name").value("Central"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.city").value("Pune"));
        verify(hotelService).create(eq(user.getId()), eq(orgId), any(CreateHotelRequest.class));
    }

    @Test
    void createIgnoresACodeAndAnyIdentityTheClientSends() throws Exception {
        UUID forged = UUID.randomUUID();
        when(hotelService.create(any(), any(), any(CreateHotelRequest.class))).thenReturn(HotelView.from(sampleHotel()));

        mockMvc.perform(authed(post(hotels())).content(
                        "{\"name\":\"Central\",\"code\":\"HACK-1\",\"organizationId\":\"" + forged + "\",\"actorId\":\"" + forged + "\"}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateHotelRequest> body = ArgumentCaptor.forClass(CreateHotelRequest.class);
        verify(hotelService).create(eq(user.getId()), eq(orgId), body.capture());
        org.junit.jupiter.api.Assertions.assertEquals("Central", body.getValue().name());
    }

    @Test
    void createValidatesTheBody() throws Exception {
        mockMvc.perform(authed(post(hotels())).content("{}")).andExpect(status().isBadRequest());
        mockMvc.perform(authed(post(hotels())).content("{\"name\":\"  \"}")).andExpect(status().isBadRequest());
        mockMvc.perform(authed(post(hotels())).content("{\"name\":\"" + "n".repeat(161) + "\"}")).andExpect(status().isBadRequest());
        mockMvc.perform(authed(post(hotels())).content("{\"name\":\"ok\",\"email\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(content().string(not(containsString("not-an-email"))));
        mockMvc.perform(authed(post(hotels())).content("{\"name\":\"ok\",\"postalCode\":\"" + "1".repeat(21) + "\"}")).andExpect(status().isBadRequest());
        verifyNoInteractions(hotelService);
    }

    @Test
    void theOriginalRenameBodyStillWorks() throws Exception {
        when(hotelService.update(any(), any(), any(), any(UpdateHotelRequest.class))).thenReturn(HotelView.from(sampleHotel()));

        mockMvc.perform(authed(put(hotel())).content("{\"name\":\"Harbor\"}")).andExpect(status().isOk());

        ArgumentCaptor<UpdateHotelRequest> body = ArgumentCaptor.forClass(UpdateHotelRequest.class);
        verify(hotelService).update(eq(user.getId()), eq(orgId), eq(hotelId), body.capture());
        org.junit.jupiter.api.Assertions.assertEquals("Harbor", body.getValue().name());
        org.junit.jupiter.api.Assertions.assertNull(body.getValue().city());
    }

    @Test
    void hotelStatusAndGetAndList() throws Exception {
        when(hotelService.changeStatus(any(), any(), any(), eq(false))).thenReturn(HotelView.from(sampleHotel()));
        when(hotelService.get(any(), any(), any())).thenReturn(HotelView.from(sampleHotel()));
        when(hotelService.list(any(), any())).thenReturn(List.of(HotelView.from(sampleHotel())));

        mockMvc.perform(authed(put(hotel() + "/status")).content("{\"active\":false}")).andExpect(status().isOk());
        mockMvc.perform(authed(put(hotel() + "/status")).content("{}")).andExpect(status().isBadRequest());
        mockMvc.perform(authed(get(hotel()))).andExpect(status().isOk()).andExpect(jsonPath("$.code").value("HTL-001"));
        mockMvc.perform(authed(get(hotels()))).andExpect(status().isOk()).andExpect(jsonPath("$[0].code").value("HTL-001"));
        verify(hotelService).changeStatus(user.getId(), orgId, hotelId, false);
    }

    @Test
    void deactivatingAHotelWithOccupiedRoomsIs409WithItsCode() throws Exception {
        when(hotelService.changeStatus(any(), any(), any(), eq(false))).thenThrow(HotelConflictException.hotelHasOccupiedRooms());

        mockMvc.perform(authed(put(hotel() + "/status")).content("{\"active\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("HOTEL_HAS_OCCUPIED_ROOMS"));
    }

    @Test
    void roleAndTenantErrorsFromTheServiceReachTheClient() throws Exception {
        when(hotelService.get(any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Your organization role does not allow this action"));
        when(hotelService.list(any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));

        mockMvc.perform(authed(get(hotel()))).andExpect(status().isForbidden()).andExpect(jsonPath("$.status").value(403));
        mockMvc.perform(authed(get(hotels()))).andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("Organization not found"));
    }

    @Test
    void aBadHotelIdInTheUrlIs400WithoutEchoingIt() throws Exception {
        mockMvc.perform(authed(get(hotels() + "/not-a-uuid")))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("not-a-uuid"))));
        verifyNoInteractions(hotelService);
    }

    // ================================================================================ room types

    private static final String TYPE_BODY = "{\"name\":\"Family\",\"category\":\"Family\",\"maxGuests\":5,"
            + "\"amenities\":[\"WiFi\"],\"beds\":[{\"bedType\":\"DOUBLE\",\"quantity\":1},{\"bedType\":\"SINGLE\",\"quantity\":2}]}";

    private RoomTypeView sampleType() {
        RoomType type = new RoomType(sampleHotel(), "Family");
        type.define("Family", "Family", null, 5, List.of("WiFi"), Map.of("DOUBLE", 1, "SINGLE", 2));
        return RoomTypeView.from(type);
    }

    @Test
    void roomTypeCreateReturns201WithBedsAndGuestLimitSeparate() throws Exception {
        when(roomTypeService.create(any(), any(), any(), any(RoomTypeRequest.class))).thenReturn(sampleType());

        mockMvc.perform(authed(post(types())).content(TYPE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.maxGuests").value(5))
                .andExpect(jsonPath("$.beds[0].bedType").value("DOUBLE"))
                .andExpect(jsonPath("$.beds[1].quantity").value(2))
                .andExpect(jsonPath("$.amenities[0]").value("WiFi"));
        verify(roomTypeService).create(eq(user.getId()), eq(orgId), eq(hotelId), any(RoomTypeRequest.class));
    }

    @Test
    void roomTypeValidationRejectsBadBodies() throws Exception {
        String noBeds = "{\"name\":\"X\",\"maxGuests\":2,\"beds\":[]}";
        String zeroGuests = "{\"name\":\"X\",\"maxGuests\":0,\"beds\":[{\"bedType\":\"DOUBLE\",\"quantity\":1}]}";
        String manyGuests = "{\"name\":\"X\",\"maxGuests\":51,\"beds\":[{\"bedType\":\"DOUBLE\",\"quantity\":1}]}";
        String zeroBeds = "{\"name\":\"X\",\"maxGuests\":2,\"beds\":[{\"bedType\":\"DOUBLE\",\"quantity\":0}]}";
        String blankBed = "{\"name\":\"X\",\"maxGuests\":2,\"beds\":[{\"bedType\":\" \",\"quantity\":1}]}";
        String noName = "{\"maxGuests\":2,\"beds\":[{\"bedType\":\"DOUBLE\",\"quantity\":1}]}";
        for (String body : List.of(noBeds, zeroGuests, manyGuests, zeroBeds, blankBed, noName)) {
            mockMvc.perform(authed(post(types())).content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(roomTypeService);
    }

    @Test
    void roomTypeListUpdateAndActive() throws Exception {
        when(roomTypeService.list(any(), any(), any(), eq(true))).thenReturn(List.of(sampleType()));
        when(roomTypeService.update(any(), any(), any(), any(), any(RoomTypeRequest.class))).thenReturn(sampleType());
        when(roomTypeService.changeActive(any(), any(), any(), any(), eq(false))).thenReturn(sampleType());

        mockMvc.perform(authed(get(types() + "?active=true"))).andExpect(status().isOk()).andExpect(jsonPath("$[0].name").value("Family"));
        mockMvc.perform(authed(put(types() + "/" + roomTypeId)).content(TYPE_BODY)).andExpect(status().isOk());
        mockMvc.perform(authed(put(types() + "/" + roomTypeId + "/active")).content("{\"active\":false}")).andExpect(status().isOk());
        verify(roomTypeService).changeActive(user.getId(), orgId, hotelId, roomTypeId, false);
    }

    @Test
    void roomTypeConflictsAndBadRequestsFromTheServiceKeepTheirCodes() throws Exception {
        when(roomTypeService.create(any(), any(), any(), any(RoomTypeRequest.class)))
                .thenThrow(HotelConflictException.roomTypeNameExists());
        when(roomTypeService.update(any(), any(), any(), any(), any(RoomTypeRequest.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "beds: each bed type may be listed only once"));

        mockMvc.perform(authed(post(types())).content(TYPE_BODY))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ROOM_TYPE_NAME_ALREADY_EXISTS"));
        mockMvc.perform(authed(put(types() + "/" + roomTypeId)).content(TYPE_BODY))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("beds: each bed type may be listed only once"));
    }

    // ================================================================================ rooms

    @Test
    void roomCreateReturns201AndTheClientCannotSetTheStatus() throws Exception {
        when(roomService.create(any(), any(), any(), any(RoomRequest.class))).thenReturn(RoomView.from(sampleRoom()));

        mockMvc.perform(authed(post(rooms())).content(
                        "{\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"G1\",\"floor\":\"Ground Floor\",\"status\":\"OCCUPIED\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roomNumber").value("G1"))
                .andExpect(jsonPath("$.floor").value("Ground Floor"))
                .andExpect(jsonPath("$.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.allowedStatusChanges[0]").value("DIRTY"))
                .andExpect(jsonPath("$.allowedStatusChanges[1]").value("MAINTENANCE"));
        verify(roomService).create(eq(user.getId()), eq(orgId), eq(hotelId), any(RoomRequest.class));
    }

    @Test
    void roomValidationRejectsBadBodies() throws Exception {
        String noType = "{\"roomNumber\":\"1\"}";
        String noNumber = "{\"roomTypeId\":\"" + roomTypeId + "\"}";
        String blankNumber = "{\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\" \\t \"}";
        String longNumber = "{\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"" + "9".repeat(21) + "\"}";
        String longFloor = "{\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"1\",\"floor\":\"" + "F".repeat(51) + "\"}";
        for (String body : List.of(noType, noNumber, blankNumber, longNumber, longFloor)) {
            mockMvc.perform(authed(post(rooms())).content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(roomService);
    }

    @Test
    void roomListPassesEveryFilterAndSummaryIsNotMistakenForARoomId() throws Exception {
        when(roomService.list(any(), any(), any(), any(), any(), eq(false), any(), any())).thenReturn(List.of(RoomView.from(sampleRoom())));
        when(roomService.summary(any(), any(), any())).thenReturn(
                new RoomSummaryView(1, Map.of(RoomStatus.AVAILABLE, 1L), List.of(new RoomSummaryView.FloorGroup("Ground Floor", 1))));

        mockMvc.perform(authed(get(rooms() + "?roomTypeId=" + roomTypeId + "&floor=Ground Floor&status=AVAILABLE&active=true")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].roomNumber").value("G1"));
        verify(roomService).list(user.getId(), orgId, hotelId, roomTypeId, "Ground Floor", false, RoomStatus.AVAILABLE, true);

        mockMvc.perform(authed(get(rooms() + "/summary")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRooms").value(1))
                .andExpect(jsonPath("$.floors[0].floor").value("Ground Floor"));
    }

    @Test
    void anUnknownStatusFilterIs400WithoutEchoingIt() throws Exception {
        mockMvc.perform(authed(get(rooms() + "?status=HAUNTED")))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("HAUNTED"))));
        verifyNoInteractions(roomService);
    }

    @Test
    void roomStatusChange() throws Exception {
        when(roomService.changeStatus(any(), any(), any(), any(), eq(RoomStatus.DIRTY))).thenReturn(RoomView.from(sampleRoom()));

        mockMvc.perform(authed(put(rooms() + "/" + roomId + "/status")).content("{\"status\":\"DIRTY\"}")).andExpect(status().isOk());
        verify(roomService).changeStatus(user.getId(), orgId, hotelId, roomId, RoomStatus.DIRTY);

        mockMvc.perform(authed(put(rooms() + "/" + roomId + "/status")).content("{}")).andExpect(status().isBadRequest());
        mockMvc.perform(authed(put(rooms() + "/" + roomId + "/status")).content("{\"status\":\"HAUNTED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("HAUNTED"))));
    }

    @Test
    void roomConflictsMapToStableCodes() throws Exception {
        when(roomService.changeStatus(any(), any(), any(), any(), eq(RoomStatus.OCCUPIED)))
                .thenThrow(new InvalidRoomStatusTransitionException(RoomStatus.AVAILABLE, RoomStatus.OCCUPIED));
        when(roomService.changeStatus(any(), any(), any(), any(), eq(RoomStatus.DIRTY)))
                .thenThrow(new OptimisticLockingFailureException("stale internal detail"));
        when(roomService.create(any(), any(), any(), any(RoomRequest.class))).thenThrow(HotelConflictException.roomNumberExists());
        when(roomService.changeActive(any(), any(), any(), any(), eq(false))).thenThrow(HotelConflictException.roomOccupied());
        when(roomService.update(any(), any(), any(), any(), any(RoomUpdateRequest.class))).thenThrow(HotelConflictException.hotelInactive());
        String body = "{\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"101\"}";
        String updateBody = "{\"version\":3,\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"101\"}";

        mockMvc.perform(authed(put(rooms() + "/" + roomId + "/status")).content("{\"status\":\"OCCUPIED\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_ROOM_STATUS_TRANSITION"));
        mockMvc.perform(authed(put(rooms() + "/" + roomId + "/status")).content("{\"status\":\"DIRTY\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"))
                .andExpect(content().string(not(containsString("stale internal detail"))));
        mockMvc.perform(authed(post(rooms())).content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ROOM_NUMBER_ALREADY_EXISTS"));
        mockMvc.perform(authed(put(rooms() + "/" + roomId + "/active")).content("{\"active\":false}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ROOM_OCCUPIED"));
        mockMvc.perform(authed(put(rooms() + "/" + roomId)).content(updateBody))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOTEL_INACTIVE"));
    }

    @Test
    void roomUpdateRequiresAVersionAndPassesItOnUnchanged() throws Exception {
        when(roomService.update(any(), any(), any(), any(), any(RoomUpdateRequest.class))).thenReturn(RoomView.from(sampleRoom()));
        String withoutVersion = "{\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"101\"}";
        String nullVersion = "{\"version\":null,\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"101\"}";
        String textVersion = "{\"version\":\"abc\",\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"101\"}";

        mockMvc.perform(authed(put(rooms() + "/" + roomId)).content(withoutVersion)).andExpect(status().isBadRequest());
        mockMvc.perform(authed(put(rooms() + "/" + roomId)).content(nullVersion)).andExpect(status().isBadRequest());
        mockMvc.perform(authed(put(rooms() + "/" + roomId)).content(textVersion)).andExpect(status().isBadRequest());
        verify(roomService, never()).update(any(), any(), any(), any(), any(RoomUpdateRequest.class));

        mockMvc.perform(authed(put(rooms() + "/" + roomId)).content(
                        "{\"version\":7,\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"101\",\"floor\":\"2\"}"))
                .andExpect(status().isOk());
        ArgumentCaptor<RoomUpdateRequest> sent = ArgumentCaptor.forClass(RoomUpdateRequest.class);
        verify(roomService).update(eq(user.getId()), eq(orgId), eq(hotelId), eq(roomId), sent.capture());
        assertEquals(7L, sent.getValue().version());
        assertEquals("2", sent.getValue().floor());
    }

    @Test
    void aStaleRoomVersionIsA409WithAStableCode() throws Exception {
        when(roomService.update(any(), any(), any(), any(), any(RoomUpdateRequest.class)))
                .thenThrow(HotelConflictException.roomVersionConflict());

        mockMvc.perform(authed(put(rooms() + "/" + roomId)).content(
                        "{\"version\":1,\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"101\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROOM_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void creatingARoomNeedsNoVersionAndAClientVersionIsIgnored() throws Exception {
        when(roomService.create(any(), any(), any(), any(RoomRequest.class))).thenReturn(RoomView.from(sampleRoom()));

        mockMvc.perform(authed(post(rooms())).content(
                        "{\"version\":99,\"roomTypeId\":\"" + roomTypeId + "\",\"roomNumber\":\"G1\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void theRoomViewShowsTheRoomTypeFlagAndTheVersion() throws Exception {
        Room room = sampleRoom();
        org.springframework.test.util.ReflectionTestUtils.setField(room, "version", 5L);
        when(roomService.get(any(), any(), any(), any())).thenReturn(RoomView.from(room));
        mockMvc.perform(authed(get(rooms() + "/" + roomId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomTypeActive").value(true))
                .andExpect(jsonPath("$.version").value(5));

        room.getRoomType().changeStatus(false);
        when(roomService.get(any(), any(), any(), any())).thenReturn(RoomView.from(room));
        mockMvc.perform(authed(get(rooms() + "/" + roomId)))
                .andExpect(jsonPath("$.roomTypeActive").value(false));
    }

    @Test
    void aBusyHotelIsA503WithAStableCodeAndNoInternals() throws Exception {
        when(roomService.changeStatus(any(), any(), any(), any(), eq(RoomStatus.DIRTY)))
                .thenThrow(new HotelBusyException(new org.springframework.dao.CannotAcquireLockException(
                        "ERROR: canceling statement due to lock timeout; SQL [select h1_0.id from hotels h1_0 for no key update]")));

        mockMvc.perform(authed(put(rooms() + "/" + roomId + "/status")).content("{\"status\":\"DIRTY\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.code").value("HOTEL_BUSY"))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(content().string(not(containsString("SQL"))))
                .andExpect(content().string(not(containsString("lock timeout"))))
                .andExpect(content().string(not(containsString("hotels"))));
    }

    @Test
    void thereIsNoDeleteEndpointForAnyOfThem() throws Exception {
        for (String path : List.of(hotel(), types() + "/" + roomTypeId, rooms() + "/" + roomId)) {
            mockMvc.perform(authed(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(path)))
                    .andExpect(status().isMethodNotAllowed());
        }
    }
}
