package com.hotelmanagement.invitation;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import java.time.Duration;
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
 * The invitation endpoints through the real security configuration and real exception advices, with the
 * InvitationService mocked (its rules are tested in InvitationServiceTest and against PostgreSQL). Checks routing,
 * the signed-in user as the only actor, validation, the exact JSON contracts and the error mappings.
 */
@WebMvcTest(controllers = {OrganizationInvitationController.class, ReceivedInvitationController.class})
@Import({SecurityConfig.class, RestAuthenticationEntryPoint.class})
class InvitationControllersWebMvcTest {

    private static final String BEARER = "Bearer good-token";
    private static final String SECRET_DETAIL = "internal-detail-must-not-leak";
    private static final Instant T0 = Instant.parse("2026-12-23T12:00:00Z");

    @Autowired MockMvc mockMvc;

    @MockitoBean JwtService jwtService;
    @MockitoBean UserRepository userRepository;
    @MockitoBean InvitationService service;

    private User actor;
    private final UUID orgId = UUID.randomUUID();
    private final UUID invitationId = UUID.randomUUID();

    @BeforeEach
    void signIn() {
        actor = new User("Olivia Owner", "owner@example.com", "placeholder-hash");
        when(jwtService.isTokenValid("good-token")).thenReturn(true);
        when(jwtService.extractUserId("good-token")).thenReturn(actor.getId());
        when(userRepository.findById(actor.getId())).thenReturn(Optional.of(actor));
    }

    // ---- fixtures ----

    private InvitationView view(InvitationStatus status) {
        return new InvitationView(invitationId, orgId, "Acme Hotels", UUID.randomUUID(), "ivy@example.com",
                OrganizationRole.ORGANIZATION_MEMBER, status,
                new InvitationView.Person(actor.getId(), "Olivia Owner"),
                T0, T0, 1, T0.plus(Duration.ofDays(7)), null, null, false);
    }

    private static MockHttpServletRequestBuilder asJson(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", BEARER);
    }

    private String base() {
        return "/api/organizations/" + orgId + "/invitations";
    }

    // ================================================================================ authentication

    @Test
    void everyEndpointRequiresAuthentication() throws Exception {
        String one = base() + "/" + invitationId;
        List<MockHttpServletRequestBuilder> requests = List.of(
                asJson(post(base()), "{\"email\":\"ivy@example.com\",\"role\":\"ORGANIZATION_MEMBER\"}"),
                get(base()),
                get(one),
                post(one + "/resend"),
                post(one + "/cancel"),
                get("/api/invitations"));
        for (MockHttpServletRequestBuilder request : requests) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().string(not(containsString("ivy@example.com"))));
        }
        verifyNoInteractions(service);
    }

    @Test
    void anInvalidTokenIs401() throws Exception {
        when(jwtService.isTokenValid("bad-token")).thenReturn(false);

        mockMvc.perform(get("/api/invitations").header("Authorization", "Bearer bad-token"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    // ================================================================================ create

    @Test
    void createReturns201WithTheInvitationNotificationSentAndALocation() throws Exception {
        when(service.create(actor.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER))
                .thenReturn(new InvitationOutcome(view(InvitationStatus.PENDING), true));

        mockMvc.perform(authed(asJson(post(base()), "{\"email\":\"ivy@example.com\",\"role\":\"ORGANIZATION_MEMBER\"}")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", base() + "/" + invitationId))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$", aMapWithSize(2)))
                .andExpect(jsonPath("$.notificationSent").value(true))
                .andExpect(jsonPath("$.invitation", aMapWithSize(15)))
                .andExpect(jsonPath("$.invitation.id").value(invitationId.toString()))
                .andExpect(jsonPath("$.invitation.organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$.invitation.organizationName").value("Acme Hotels"))
                .andExpect(jsonPath("$.invitation.invitedEmail").value("ivy@example.com"))
                .andExpect(jsonPath("$.invitation.role").value("ORGANIZATION_MEMBER"))
                .andExpect(jsonPath("$.invitation.status").value("PENDING"))
                .andExpect(jsonPath("$.invitation.invitedBy.id").value(actor.getId().toString()))
                .andExpect(jsonPath("$.invitation.invitedBy.name").value("Olivia Owner"))
                .andExpect(jsonPath("$.invitation.sendCount").value(1))
                .andExpect(jsonPath("$.invitation.createdAt").value("2026-12-23T12:00:00Z"))
                .andExpect(jsonPath("$.invitation.expiresAt").value("2026-12-30T12:00:00Z"))
                .andExpect(jsonPath("$.invitation.closedAt").doesNotExist())
                .andExpect(jsonPath("$.invitation.cancelledBy").doesNotExist())
                .andExpect(jsonPath("$.invitation.cancelledBySystem").value(false));
    }

    @Test
    void aFailedNotificationIsReportedAsFalseWithStill201() throws Exception {
        when(service.create(any(), any(), anyString(), any()))
                .thenReturn(new InvitationOutcome(view(InvitationStatus.PENDING), false));

        mockMvc.perform(authed(asJson(post(base()), "{\"email\":\"ivy@example.com\",\"role\":\"ORGANIZATION_MEMBER\"}")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.notificationSent").value(false));
    }

    @Test
    void theActorAndOrganizationComeOnlyFromThePrincipalAndThePath() throws Exception {
        UUID forged = UUID.randomUUID();
        when(service.create(any(), any(), anyString(), any()))
                .thenReturn(new InvitationOutcome(view(InvitationStatus.PENDING), true));

        mockMvc.perform(authed(asJson(post(base()),
                        "{\"email\":\"ivy@example.com\",\"role\":\"ORGANIZATION_MEMBER\","
                                + "\"organizationId\":\"" + forged + "\",\"actorId\":\"" + forged + "\","
                                + "\"invitedByUserId\":\"" + forged + "\",\"userId\":\"" + forged + "\"}")))
                .andExpect(status().isCreated());

        verify(service).create(actor.getId(), orgId, "ivy@example.com", OrganizationRole.ORGANIZATION_MEMBER);
        verify(service, never()).create(eq(forged), any(), anyString(), any());
        verify(service, never()).create(any(), eq(forged), anyString(), any());
    }

    // ================================================================================ validation

    @Test
    void invalidCreateBodiesAre400WithTheStandardErrorShapeAndNeverReachTheService() throws Exception {
        String longEmail = "a".repeat(250) + "@example.com";
        List<String> bodies = List.of(
                "{\"role\":\"ORGANIZATION_MEMBER\"}",
                "{\"email\":\"\",\"role\":\"ORGANIZATION_MEMBER\"}",
                "{\"email\":\"   \",\"role\":\"ORGANIZATION_MEMBER\"}",
                "{\"email\":\"not-an-email\",\"role\":\"ORGANIZATION_MEMBER\"}",
                "{\"email\":\"" + longEmail + "\",\"role\":\"ORGANIZATION_MEMBER\"}",
                "{\"email\":\"ivy@example.com\"}",
                "{\"email\":\"ivy@example.com\",\"role\":null}");
        for (String body : bodies) {
            mockMvc.perform(authed(asJson(post(base()), body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.message").isNotEmpty())
                    .andExpect(jsonPath("$.errors").isArray());
        }
        verifyNoInteractions(service);
    }

    @Test
    void validationMessagesNameTheFieldWithoutEchoingTheRejectedValue() throws Exception {
        mockMvc.perform(authed(asJson(post(base()), "{\"email\":\"definitely-not-valid\",\"role\":\"ORGANIZATION_MEMBER\"}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0]", containsString("email")))
                .andExpect(content().string(not(containsString("definitely-not-valid"))));
    }

    @Test
    void anUnknownRoleAndMalformedOrMissingBodiesAre400() throws Exception {
        for (String body : List.of("{\"email\":\"ivy@example.com\",\"role\":\"SUPER_ADMIN\"}",
                "{\"email\":\"ivy@example.com\",\"role\":\"ORGANIZATION_MANAGER\"}",
                "{not json", "")) {
            mockMvc.perform(authed(asJson(post(base()), body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.message").value("Malformed request body"));
        }
        verifyNoInteractions(service);
    }

    @Test
    void aNonJsonBodyIs415() throws Exception {
        mockMvc.perform(authed(post(base()).contentType(MediaType.TEXT_PLAIN).content("x")))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.status").value(415));
        verifyNoInteractions(service);
    }

    @Test
    void malformedPathIdsAre400WithoutEchoingTheValue() throws Exception {
        String body = "{\"email\":\"ivy@example.com\",\"role\":\"ORGANIZATION_MEMBER\"}";
        mockMvc.perform(authed(asJson(post("/api/organizations/not-a-uuid/invitations"), body)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for 'organizationId'"))
                .andExpect(content().string(not(containsString("not-a-uuid"))));
        mockMvc.perform(authed(get(base() + "/12345")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for 'invitationId'"));
        mockMvc.perform(authed(post(base() + "/12345/resend"))).andExpect(status().isBadRequest());
        mockMvc.perform(authed(post(base() + "/12345/cancel"))).andExpect(status().isBadRequest());
        mockMvc.perform(authed(get("/api/organizations/xyz/invitations"))).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    // ================================================================================ list and filter

    @Test
    void listWithoutAFilterPassesNullAndReturnsTheViews() throws Exception {
        when(service.list(actor.getId(), orgId, null)).thenReturn(List.of(view(InvitationStatus.PENDING), view(InvitationStatus.EXPIRED)));

        mockMvc.perform(authed(get(base())))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0]", aMapWithSize(15)))
                .andExpect(jsonPath("$[0].status").value("PENDING"))
                .andExpect(jsonPath("$[1].status").value("EXPIRED"));
    }

    @Test
    void everyStatusValueIsAcceptedAsAFilter() throws Exception {
        for (InvitationStatus wanted : InvitationStatus.values()) {
            when(service.list(actor.getId(), orgId, wanted)).thenReturn(List.of(view(wanted)));

            mockMvc.perform(authed(get(base()).param("status", wanted.name())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(1)))
                    .andExpect(jsonPath("$[0].status").value(wanted.name()));
        }
    }

    @Test
    void anEmptyListIsAnEmptyArray() throws Exception {
        when(service.list(actor.getId(), orgId, null)).thenReturn(List.of());

        mockMvc.perform(authed(get(base())))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void anUnknownStatusFilterIs400AndIsNotEchoed() throws Exception {
        for (String bad : List.of("bogus", "pending", "ACCEPTED_ISH")) {
            mockMvc.perform(authed(get(base()).param("status", bad)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Invalid value for 'status'"))
                    .andExpect(content().string(not(containsString(bad))));
        }
        verifyNoInteractions(service);
    }

    // ================================================================================ get

    @Test
    void getReturnsOneInvitationOfThisOrganization() throws Exception {
        when(service.get(actor.getId(), orgId, invitationId)).thenReturn(view(InvitationStatus.PENDING));

        mockMvc.perform(authed(get(base() + "/" + invitationId)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$", aMapWithSize(15)))
                .andExpect(jsonPath("$.id").value(invitationId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void anInvitationOfAnotherOrganizationIs404WithTheStandardBody() throws Exception {
        UUID foreign = UUID.randomUUID();
        when(service.get(actor.getId(), orgId, foreign))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation not found"));

        mockMvc.perform(authed(get(base() + "/" + foreign)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Invitation not found"));
    }

    @Test
    void notBeingAnActiveMemberIs404AndBeingAPlainMemberIs403() throws Exception {
        when(service.list(actor.getId(), orgId, null))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));
        mockMvc.perform(authed(get(base())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Organization not found"));

        when(service.get(actor.getId(), orgId, invitationId))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Your organization role does not allow this action"));
        mockMvc.perform(authed(get(base() + "/" + invitationId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    // ================================================================================ resend and cancel

    @Test
    void resendReturns200WithNotificationSent() throws Exception {
        when(service.resend(actor.getId(), orgId, invitationId))
                .thenReturn(new InvitationOutcome(view(InvitationStatus.PENDING), false));

        mockMvc.perform(authed(post(base() + "/" + invitationId + "/resend")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", aMapWithSize(2)))
                .andExpect(jsonPath("$.notificationSent").value(false))
                .andExpect(jsonPath("$.invitation.id").value(invitationId.toString()));
    }

    @Test
    void resendWithinTheIntervalIs429WithRetryAfter() throws Exception {
        when(service.resend(actor.getId(), orgId, invitationId))
                .thenThrow(new InvitationResendTooSoonException(SECRET_DETAIL, Duration.ofMinutes(40)));

        mockMvc.perform(authed(post(base() + "/" + invitationId + "/resend")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "2400"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(content().string(not(containsString(SECRET_DETAIL))));
    }

    @Test
    void cancelReturns200WithTheCancelledInvitation() throws Exception {
        InvitationView cancelled = new InvitationView(invitationId, orgId, "Acme Hotels", UUID.randomUUID(), "ivy@example.com",
                OrganizationRole.ORGANIZATION_MEMBER, InvitationStatus.CANCELLED,
                new InvitationView.Person(actor.getId(), "Olivia Owner"), T0, T0, 1, T0.plus(Duration.ofDays(7)),
                T0.plusSeconds(60), new InvitationView.Person(actor.getId(), "Olivia Owner"), false);
        when(service.cancel(actor.getId(), orgId, invitationId)).thenReturn(cancelled);

        mockMvc.perform(authed(post(base() + "/" + invitationId + "/cancel")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", aMapWithSize(15)))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.closedAt").value("2026-12-23T12:01:00Z"))
                .andExpect(jsonPath("$.cancelledBy.id").value(actor.getId().toString()))
                .andExpect(jsonPath("$.cancelledBySystem").value(false));
    }

    @Test
    void cancellingAnInvitationThatIsNoLongerPendingIs409() throws Exception {
        when(service.cancel(actor.getId(), orgId, invitationId)).thenThrow(new InvitationNotPendingException(SECRET_DETAIL));

        mockMvc.perform(authed(post(base() + "/" + invitationId + "/cancel")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVITATION_NOT_PENDING"))
                .andExpect(content().string(not(containsString(SECRET_DETAIL))));
    }

    @Test
    void resendAndCancelTakeTheActorFromThePrincipalEvenWithAForgedBody() throws Exception {
        UUID forged = UUID.randomUUID();
        when(service.cancel(any(), any(), any())).thenReturn(view(InvitationStatus.CANCELLED));

        mockMvc.perform(authed(asJson(post(base() + "/" + invitationId + "/cancel"), "{\"actorId\":\"" + forged + "\"}")))
                .andExpect(status().isOk());

        verify(service).cancel(actor.getId(), orgId, invitationId);
        verify(service, never()).cancel(eq(forged), any(), any());
    }

    // ================================================================================ error mappings

    @Test
    void serviceExceptionsKeepTheirStatusesAndCodes() throws Exception {
        String body = "{\"email\":\"ivy@example.com\",\"role\":\"ORGANIZATION_MEMBER\"}";
        record Case(RuntimeException thrown, int status, String code) {}
        List<Case> cases = List.of(
                new Case(new EmailNotVerifiedException(), 403, "EMAIL_NOT_VERIFIED"),
                new Case(new AlreadyMemberException(SECRET_DETAIL), 409, "ALREADY_MEMBER"),
                new Case(new InvitationAlreadyPendingException(SECRET_DETAIL), 409, "INVITATION_ALREADY_PENDING"),
                new Case(new InvitationLimitReachedException(SECRET_DETAIL), 409, "INVITATION_LIMIT_REACHED"),
                new Case(new DeclineCooldownException(SECRET_DETAIL, Duration.ofMinutes(30)), 429, "RATE_LIMITED"));
        for (Case c : cases) {
            // doThrow, not when(...).thenThrow(...): calling the mock inside when() would throw the PREVIOUS stub.
            doThrow(c.thrown()).when(service).create(any(), any(), anyString(), any());

            mockMvc.perform(authed(asJson(post(base()), body)))
                    .andExpect(status().is(c.status()))
                    .andExpect(jsonPath("$.status").value(c.status()))
                    .andExpect(jsonPath("$.code").value(c.code()))
                    .andExpect(content().string(not(containsString(SECRET_DETAIL))));
        }
    }

    @Test
    void aRefusedRoleAndAnUnknownInviteeUseTheStandardErrorShape() throws Exception {
        String body = "{\"email\":\"ivy@example.com\",\"role\":\"ORGANIZATION_ADMIN\"}";
        // doThrow, because the same method is stubbed twice in this test (see the note in the loop above).
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Organization admins can only assign the member role"))
                .when(service).create(any(), any(), anyString(), any());
        mockMvc.perform(authed(asJson(post(base()), body)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("Organization admins can only assign the member role"));

        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "No user can be invited with that email address"))
                .when(service).create(any(), any(), anyString(), any());
        mockMvc.perform(authed(asJson(post(base()), body)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("No user can be invited with that email address"));
    }

    @Test
    void anUnexpectedFailureIsAGeneric500() throws Exception {
        when(service.list(any(), any(), any())).thenThrow(new IllegalStateException(SECRET_DETAIL));

        mockMvc.perform(authed(get(base())))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Internal server error"))
                .andExpect(content().string(not(containsString(SECRET_DETAIL))));
    }

    @Test
    void unsupportedMethodsAreRejectedAndNothingElseIsExposed() throws Exception {
        mockMvc.perform(authed(delete(base() + "/" + invitationId))).andExpect(status().isMethodNotAllowed());
        mockMvc.perform(authed(get(base() + "/" + invitationId + "/cancel"))).andExpect(status().isMethodNotAllowed());
        mockMvc.perform(authed(post("/api/invitations"))).andExpect(status().isMethodNotAllowed());
        // Accept and decline are POST only (their behavior is tested in InvitationDecisionControllerWebMvcTest).
        mockMvc.perform(authed(get("/api/invitations/" + invitationId + "/accept"))).andExpect(status().isMethodNotAllowed());
        mockMvc.perform(authed(delete("/api/invitations/" + invitationId + "/decline"))).andExpect(status().isMethodNotAllowed());
        mockMvc.perform(authed(post("/api/invitations/" + invitationId + "/anything-else"))).andExpect(status().isNotFound());
        verifyNoInteractions(service);
    }

    // ================================================================================ received invitations

    @Test
    void theInvitedUserSeesExactlySevenFieldsPerInvitation() throws Exception {
        UUID inviteId = UUID.randomUUID();
        when(service.listReceived(actor.getId())).thenReturn(List.of(new ReceivedInvitationView(
                inviteId, orgId, "Acme Hotels", OrganizationRole.ORGANIZATION_ADMIN, "Olivia Owner", T0, T0.plus(Duration.ofDays(7)))));

        mockMvc.perform(authed(get("/api/invitations")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0]", aMapWithSize(7)))
                .andExpect(jsonPath("$[0].id").value(inviteId.toString()))
                .andExpect(jsonPath("$[0].organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$[0].organizationName").value("Acme Hotels"))
                .andExpect(jsonPath("$[0].role").value("ORGANIZATION_ADMIN"))
                .andExpect(jsonPath("$[0].invitedByName").value("Olivia Owner"))
                .andExpect(jsonPath("$[0].createdAt").value("2026-12-23T12:00:00Z"))
                .andExpect(jsonPath("$[0].expiresAt").value("2026-12-30T12:00:00Z"))
                .andExpect(jsonPath("$[0].invitedEmail").doesNotExist())
                .andExpect(jsonPath("$[0].invitedUserId").doesNotExist())
                .andExpect(jsonPath("$[0].sendCount").doesNotExist())
                .andExpect(jsonPath("$[0].status").doesNotExist())
                .andExpect(content().string(not(containsString("@"))));
    }

    @Test
    void theReceivedListIsAlwaysTheCallersOwnWhateverTheQueryAsks() throws Exception {
        UUID other = UUID.randomUUID();
        when(service.listReceived(actor.getId())).thenReturn(List.of());

        mockMvc.perform(authed(get("/api/invitations").param("userId", other.toString()).param("email", "x@example.com")))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        verify(service).listReceived(actor.getId());
        verify(service, never()).listReceived(other);
    }
}
