package com.hotelmanagement.common;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import com.hotelmanagement.auth.AuthController;
import com.hotelmanagement.auth.AuthService;
import com.hotelmanagement.auth.InvalidCredentialsException;
import com.hotelmanagement.auth.DuplicateEmailException;
import com.hotelmanagement.auth.JwtService;
import com.hotelmanagement.auth.LoginService;
import com.hotelmanagement.auth.RestAuthenticationEntryPoint;
import com.hotelmanagement.auth.verification.EmailVerificationService;
import com.hotelmanagement.config.SecurityConfig;
import com.hotelmanagement.hotel.CreateHotelRequest;
import com.hotelmanagement.hotel.HotelController;
import com.hotelmanagement.hotel.HotelService;
import com.hotelmanagement.organization.OrganizationController;
import com.hotelmanagement.organization.OrganizationMembershipController;
import com.hotelmanagement.organization.OrganizationMembershipService;
import com.hotelmanagement.organization.OrganizationService;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

/**
 * Web-layer tests of authentication and error responses. No database and no real JWT secret:
 * the services and repositories are mocks, the real SecurityConfig and exception handlers are used.
 */
@WebMvcTest(controllers = {
        AuthController.class,
        OrganizationController.class,
        HotelController.class,
        OrganizationMembershipController.class})
@Import({SecurityConfig.class, RestAuthenticationEntryPoint.class})
class ApiErrorHandlingWebMvcTest {

    private static final String BEARER = "Bearer good-token";
    private static final String UNKNOWN_ORG = "00000000-0000-0000-0000-000000000000";

    @Autowired MockMvc mockMvc;

    @MockitoBean JwtService jwtService;
    @MockitoBean UserRepository userRepository;
    @MockitoBean OrganizationService organizationService;
    @MockitoBean HotelService hotelService;
    @MockitoBean OrganizationMembershipService membershipService;
    @MockitoBean AuthService authService;
    @MockitoBean LoginService loginService;
    @MockitoBean EmailVerificationService emailVerificationService;

    private UUID userId;

    @BeforeEach
    void signInAsActiveUser() {
        userId = UUID.randomUUID();
        User user = mock(User.class);
        when(user.getId()).thenReturn(userId);
        when(user.isActive()).thenReturn(true);

        when(jwtService.isTokenValid("good-token")).thenReturn(true);
        when(jwtService.extractUserId("good-token")).thenReturn(userId);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
    }

    // ---- authentication: 401 only for a missing or invalid token ----

    @Test
    void missingTokenIs401() throws Exception {
        mockMvc.perform(get("/api/organizations"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Authentication required"));
    }

    @Test
    void invalidTokenIs401() throws Exception {
        when(jwtService.isTokenValid("bad-token")).thenReturn(false);

        mockMvc.perform(get("/api/organizations").header("Authorization", "Bearer bad-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Authentication required"));
    }

    @Test
    void validTokenForInactiveUserIs401() throws Exception {
        UUID inactiveId = UUID.randomUUID();
        User inactive = mock(User.class);
        when(inactive.isActive()).thenReturn(false);
        when(jwtService.isTokenValid("inactive-token")).thenReturn(true);
        when(jwtService.extractUserId("inactive-token")).thenReturn(inactiveId);
        when(userRepository.findById(inactiveId)).thenReturn(Optional.of(inactive));

        mockMvc.perform(get("/api/organizations").header("Authorization", "Bearer inactive-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpointsStayProtectedForEveryMethod() throws Exception {
        mockMvc.perform(get("/api/organizations/" + UNKNOWN_ORG + "/memberships"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/organizations").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }

    // ---- real statuses reach the client ----

    @Test
    void unknownOrganizationIs404WithItsMessage() throws Exception {
        when(hotelService.list(any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));

        mockMvc.perform(get("/api/organizations/" + UNKNOWN_ORG + "/hotels").header("Authorization", BEARER))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Organization not found"));
    }

    @Test
    void badUuidInUrlIs400WithoutEchoingTheValue() throws Exception {
        mockMvc.perform(get("/api/organizations/not-a-uuid/hotels").header("Authorization", BEARER))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Invalid value for 'id'"))
                .andExpect(content().string(not(containsString("not-a-uuid"))));
    }

    @Test
    void emptyNameFailsValidationWith400() throws Exception {
        mockMvc.perform(post("/api/organizations")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value(containsString("name")))
                .andExpect(jsonPath("$.errors[0]").value(containsString("name")));
    }

    @Test
    void malformedJsonIs400() throws Exception {
        mockMvc.perform(post("/api/organizations")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed request body"));
    }

    @Test
    void forbiddenIs403() throws Exception {
        when(membershipService.list(any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient role"));

        mockMvc.perform(get("/api/organizations/" + UNKNOWN_ORG + "/memberships").header("Authorization", BEARER))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("Insufficient role"));
    }

    @Test
    void duplicateMembershipIs409() throws Exception {
        when(membershipService.add(any(), any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "User is already a member"));

        mockMvc.perform(post("/api/organizations/" + UNKNOWN_ORG + "/memberships")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"someone@example.com\",\"role\":\"ORGANIZATION_MEMBER\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("User is already a member"));
    }

    @Test
    void unsupportedMethodIs405NotAServerError() throws Exception {
        mockMvc.perform(patch("/api/organizations").header("Authorization", BEARER))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.status").value(405));
        mockMvc.perform(delete("/api/organizations").header("Authorization", BEARER))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void unexpectedFailureIs500WithAGenericMessageOnly() throws Exception {
        when(hotelService.list(any(), any()))
                .thenThrow(new IllegalStateException("db password is hunter2"));

        mockMvc.perform(get("/api/organizations/" + UNKNOWN_ORG + "/hotels").header("Authorization", BEARER))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.message").value("Internal server error"))
                .andExpect(content().string(not(containsString("hunter2"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))))
                .andExpect(content().string(not(containsString("trace"))));
    }

    // ---- organization and hotel endpoints use the authenticated user, never a client-supplied identity ----

    @Test
    void everyOrganizationAndHotelEndpointRequiresAuthentication() throws Exception {
        String json = "{\"name\":\"x\"}";
        String hotel = "/api/organizations/" + UNKNOWN_ORG + "/hotels/" + UNKNOWN_ORG;
        mockMvc.perform(get("/api/organizations/" + UNKNOWN_ORG + "/hotels")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/organizations/" + UNKNOWN_ORG + "/hotels")
                .contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/organizations/" + UNKNOWN_ORG)
                .contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(hotel)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(hotel).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put(hotel + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void listingOrganizationsIsScopedToTheAuthenticatedUser() throws Exception {
        when(organizationService.list(userId)).thenReturn(List.of());

        mockMvc.perform(get("/api/organizations").header("Authorization", BEARER))
                .andExpect(status().isOk());

        verify(organizationService).list(userId);
    }

    @Test
    void hotelEndpointsPassTheAuthenticatedUserAndThePathOrganization() throws Exception {
        UUID orgId = UUID.fromString(UNKNOWN_ORG);
        when(hotelService.list(any(), any())).thenReturn(List.of());

        mockMvc.perform(get("/api/organizations/" + UNKNOWN_ORG + "/hotels").header("Authorization", BEARER))
                .andExpect(status().isOk());

        verify(hotelService).list(eq(userId), eq(orgId));
    }

    @Test
    void roleRestrictionsFromTheServiceReachTheClientAs403() throws Exception {
        when(organizationService.renameOrganization(any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Your organization role does not allow this action"));
        when(hotelService.create(any(), any(), any(CreateHotelRequest.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Your organization role does not allow this action"));

        mockMvc.perform(put("/api/organizations/" + UNKNOWN_ORG).header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"New name\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
        mockMvc.perform(post("/api/organizations/" + UNKNOWN_ORG + "/hotels").header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Annex\"}"))
                .andExpect(status().isForbidden());
    }

    // ---- login and register errors use the same JSON shape ----

    @Test
    void invalidCredentialsIs401InTheCommonShape() throws Exception {
        when(loginService.login(any())).thenThrow(new InvalidCredentialsException());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@example.com\",\"password\":\"whatever\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    @Test
    void duplicateRegistrationIs409InTheCommonShape() throws Exception {
        when(authService.register(any())).thenThrow(new DuplicateEmailException("An account with this email already exists"));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"A\",\"email\":\"a@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("An account with this email already exists"));
    }

    @Test
    void loginAndRegisterStayPublicButOnlyForPost() throws Exception {
        mockMvc.perform(get("/api/auth/login")).andExpect(status().isUnauthorized());
    }

    // ---- the /error dispatch ----

    @Test
    void internalErrorDispatchKeepsTheRealStatusInsteadOf401() throws Exception {
        // What the servlet container does after sendError(404): re-dispatch to /error, no token.
        mockMvc.perform(get("/error")
                        .accept(MediaType.APPLICATION_JSON)
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404)
                        .with(request -> {
                            request.setDispatcherType(DispatcherType.ERROR);
                            return request;
                        }))
                .andExpect(status().isNotFound());
    }

    @Test
    void directRequestToErrorStillRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/error").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized());
    }
}
