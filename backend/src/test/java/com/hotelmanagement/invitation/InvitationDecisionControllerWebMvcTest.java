package com.hotelmanagement.invitation;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hotelmanagement.auth.JwtService;
import com.hotelmanagement.auth.RestAuthenticationEntryPoint;
import com.hotelmanagement.auth.verification.EmailNotVerifiedException;
import com.hotelmanagement.config.SecurityConfig;
import com.hotelmanagement.organization.OrganizationRole;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.time.Instant;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

/**
 * POST /api/invitations/{id}/accept and /decline through the real security configuration and the real exception
 * advices, with InvitationService mocked (its rules are tested in InvitationDecisionServiceTest and against
 * PostgreSQL). Checks routing, that the signed-in user is the only actor, the exact JSON contract and every error
 * mapping.
 */
@WebMvcTest(controllers = ReceivedInvitationController.class)
@Import({SecurityConfig.class, RestAuthenticationEntryPoint.class})
class InvitationDecisionControllerWebMvcTest {

    private static final String BEARER = "Bearer good-token";
    private static final String SECRET_DETAIL = "internal-detail-must-not-leak";
    private static final Instant CLOSED = Instant.parse("2026-12-24T12:01:00Z");

    @Autowired MockMvc mockMvc;

    @MockitoBean JwtService jwtService;
    @MockitoBean UserRepository userRepository;
    @MockitoBean InvitationService service;

    private User user;
    private final UUID invitationId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID membershipId = UUID.randomUUID();

    @BeforeEach
    void signIn() {
        user = new User("Ivy Invitee", "ivy@example.com", "placeholder-hash");
        when(jwtService.isTokenValid("good-token")).thenReturn(true);
        when(jwtService.extractUserId("good-token")).thenReturn(user.getId());
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
    }

    private MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", BEARER);
    }

    private String accept() {
        return "/api/invitations/" + invitationId + "/accept";
    }

    private String decline() {
        return "/api/invitations/" + invitationId + "/decline";
    }

    private InvitationDecisionView accepted(boolean reactivated) {
        return new InvitationDecisionView(invitationId, InvitationStatus.ACCEPTED, orgId, "Acme Hotels",
                OrganizationRole.ORGANIZATION_ADMIN, membershipId, "ACTIVE", reactivated, CLOSED);
    }

    private InvitationDecisionView declined() {
        return new InvitationDecisionView(invitationId, InvitationStatus.DECLINED, orgId, "Acme Hotels",
                OrganizationRole.ORGANIZATION_ADMIN, null, null, false, CLOSED);
    }

    // ================================================================================ authentication

    @Test
    void bothEndpointsRequireAuthentication() throws Exception {
        for (String path : List.of(accept(), decline())) {
            mockMvc.perform(post(path)).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(service);
    }

    @Test
    void anInvalidTokenIs401() throws Exception {
        when(jwtService.isTokenValid("bad-token")).thenReturn(false);

        mockMvc.perform(post(accept()).header("Authorization", "Bearer bad-token")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(decline()).header("Authorization", "Bearer bad-token")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    // ================================================================================ accept

    @Test
    void acceptReturns200WithTheMembershipAndNeverCached() throws Exception {
        when(service.accept(user.getId(), invitationId)).thenReturn(accepted(false));

        mockMvc.perform(authed(post(accept())))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$", aMapWithSize(9)))
                .andExpect(jsonPath("$.invitationId").value(invitationId.toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$.organizationName").value("Acme Hotels"))
                .andExpect(jsonPath("$.role").value("ORGANIZATION_ADMIN"))
                .andExpect(jsonPath("$.membershipId").value(membershipId.toString()))
                .andExpect(jsonPath("$.membershipStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.reactivated").value(false))
                .andExpect(jsonPath("$.closedAt").value("2026-12-24T12:01:00Z"))
                .andExpect(content().string(not(containsString("ivy@example.com"))));
        verify(service).accept(user.getId(), invitationId);
    }

    @Test
    void acceptReportsAReactivation() throws Exception {
        when(service.accept(user.getId(), invitationId)).thenReturn(accepted(true));

        mockMvc.perform(authed(post(accept())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reactivated").value(true));
    }

    @Test
    void theSignedInUserIsTheOnlyActorWhateverTheRequestCarries() throws Exception {
        UUID other = UUID.randomUUID();
        when(service.accept(user.getId(), invitationId)).thenReturn(accepted(false));

        mockMvc.perform(authed(post(accept()).param("userId", other.toString()).param("organizationId", other.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + other + "\",\"actorId\":\"" + other + "\",\"organizationId\":\"" + other + "\"}")))
                .andExpect(status().isOk());

        verify(service).accept(user.getId(), invitationId);
        verify(service, never()).accept(other, invitationId);
    }

    // ================================================================================ decline

    @Test
    void declineReturns200WithoutAMembershipAndNeverCached() throws Exception {
        when(service.decline(user.getId(), invitationId)).thenReturn(declined());

        mockMvc.perform(authed(post(decline())))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.invitationId").value(invitationId.toString()))
                .andExpect(jsonPath("$.status").value("DECLINED"))
                .andExpect(jsonPath("$.organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$.organizationName").value("Acme Hotels"))
                .andExpect(jsonPath("$.role").value("ORGANIZATION_ADMIN"))
                .andExpect(jsonPath("$.membershipId").doesNotExist())
                .andExpect(jsonPath("$.membershipStatus").doesNotExist())
                .andExpect(jsonPath("$.reactivated").value(false))
                .andExpect(jsonPath("$.closedAt").value("2026-12-24T12:01:00Z"))
                .andExpect(content().string(not(containsString("ivy@example.com"))));
        verify(service).decline(user.getId(), invitationId);
        verify(service, never()).accept(any(), any());
    }

    @Test
    void declineAlsoIgnoresAnyIdTheRequestCarries() throws Exception {
        UUID other = UUID.randomUUID();
        when(service.decline(user.getId(), invitationId)).thenReturn(declined());

        mockMvc.perform(authed(post(decline()).param("userId", other.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + other + "\"}")))
                .andExpect(status().isOk());

        verify(service).decline(user.getId(), invitationId);
        verify(service, never()).decline(other, invitationId);
    }

    // ================================================================================ errors

    private record Case(RuntimeException thrown, int status, String code) {}

    private static List<Case> sharedErrors() {
        return List.of(
                new Case(new InvitationExpiredException(SECRET_DETAIL), 410, "INVITATION_EXPIRED"),
                new Case(new InvitationNotPendingException(SECRET_DETAIL), 409, "INVITATION_NOT_PENDING"));
    }

    @Test
    void acceptMapsEveryServiceErrorToItsStatusAndStableCode() throws Exception {
        List<Case> cases = new java.util.ArrayList<>(sharedErrors());
        cases.add(new Case(new EmailNotVerifiedException(), 403, "EMAIL_NOT_VERIFIED"));
        cases.add(new Case(new MembershipSuspendedException(SECRET_DETAIL), 403, "MEMBERSHIP_SUSPENDED"));
        cases.add(new Case(new AlreadyMemberException(SECRET_DETAIL), 409, "ALREADY_MEMBER"));
        cases.add(new Case(new InviterNoLongerAuthorizedException(SECRET_DETAIL), 409, "INVITER_NO_LONGER_AUTHORIZED"));
        for (Case c : cases) {
            // doThrow, not when(...).thenThrow(...): calling the mock inside when() would throw the PREVIOUS stub.
            doThrow(c.thrown()).when(service).accept(any(), any());

            mockMvc.perform(authed(post(accept())))
                    .andExpect(status().is(c.status()))
                    .andExpect(jsonPath("$.status").value(c.status()))
                    .andExpect(jsonPath("$.code").value(c.code()))
                    .andExpect(content().string(not(containsString(SECRET_DETAIL))));
        }
    }

    @Test
    void declineMapsEveryServiceErrorToItsStatusAndStableCode() throws Exception {
        for (Case c : sharedErrors()) {
            doThrow(c.thrown()).when(service).decline(any(), any());

            mockMvc.perform(authed(post(decline())))
                    .andExpect(status().is(c.status()))
                    .andExpect(jsonPath("$.code").value(c.code()))
                    .andExpect(content().string(not(containsString(SECRET_DETAIL))));
        }
    }

    @Test
    void anInvitationThatIsNotTheCallersIs404ForBothEndpointsWithTheStandardShape() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation not found")).when(service).accept(any(), any());
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation not found")).when(service).decline(any(), any());

        mockMvc.perform(authed(post(accept())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Invitation not found"));
        mockMvc.perform(authed(post(decline())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Invitation not found"));
    }

    @Test
    void anUnexpectedFailureIsAGeneric500() throws Exception {
        doThrow(new IllegalStateException(SECRET_DETAIL)).when(service).accept(any(), any());
        doThrow(new IllegalStateException(SECRET_DETAIL)).when(service).decline(any(), any());

        for (String path : List.of(accept(), decline())) {
            mockMvc.perform(authed(post(path)))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.message").value("Internal server error"))
                    .andExpect(content().string(not(containsString(SECRET_DETAIL))));
        }
    }

    @Test
    void malformedIdsAre400WithoutEchoingTheValueAndNeverReachTheService() throws Exception {
        for (String path : List.of("/api/invitations/not-a-uuid/accept", "/api/invitations/12345/decline")) {
            mockMvc.perform(authed(post(path)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Invalid value for 'invitationId'"))
                    .andExpect(content().string(not(containsString("not-a-uuid"))));
        }
        verifyNoInteractions(service);
    }
}
