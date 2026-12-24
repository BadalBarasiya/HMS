package com.hotelmanagement.invitation;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hotelmanagement.auth.JwtService;
import com.hotelmanagement.auth.RestAuthenticationEntryPoint;
import com.hotelmanagement.auth.verification.EmailAlreadyVerifiedException;
import com.hotelmanagement.auth.verification.EmailNotVerifiedException;
import com.hotelmanagement.config.SecurityConfig;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Checks how every invitation exception is turned into an HTTP response, through the real exception
 * advices and the real security configuration. A small test-only controller throws the exception named in
 * the URL; there is no database and no real invitation service.
 */
@WebMvcTest(controllers = InvitationExceptionHandlerWebMvcTest.ThrowingController.class)
@Import({SecurityConfig.class, RestAuthenticationEntryPoint.class,
        InvitationExceptionHandlerWebMvcTest.ThrowingController.class})
class InvitationExceptionHandlerWebMvcTest {

    private static final String BEARER = "Bearer good-token";
    private static final String SECRET_DETAIL = "internal-detail-must-not-leak";

    @Autowired MockMvc mockMvc;

    @MockitoBean JwtService jwtService;
    @MockitoBean UserRepository userRepository;

    @RestController
    @RequestMapping("/api/test-invitation-errors")
    public static class ThrowingController {

        @GetMapping("/{kind}")
        public String fail(@PathVariable("kind") String kind) {
            throw switch (kind) {
                case "email-not-verified" -> new EmailNotVerifiedException();
                case "expired" -> new InvitationExpiredException(SECRET_DETAIL);
                case "not-pending" -> new InvitationNotPendingException(SECRET_DETAIL);
                case "resend-1h" -> new InvitationResendTooSoonException(SECRET_DETAIL, Duration.ofHours(1));
                case "resend-fraction" -> new InvitationResendTooSoonException(SECRET_DETAIL, Duration.ofMillis(3_599_500));
                case "resend-tiny" -> new InvitationResendTooSoonException(SECRET_DETAIL, Duration.ofMillis(1));
                case "cooldown-90m" -> new DeclineCooldownException(SECRET_DETAIL, Duration.ofMinutes(90));
                case "limit" -> new InvitationLimitReachedException(SECRET_DETAIL);
                case "already-pending" -> new InvitationAlreadyPendingException(SECRET_DETAIL);
                case "already-member" -> new AlreadyMemberException(SECRET_DETAIL);
                case "inviter" -> new InviterNoLongerAuthorizedException(SECRET_DETAIL);
                case "suspended" -> new MembershipSuspendedException(SECRET_DETAIL);
                case "email-already-verified" -> new EmailAlreadyVerifiedException();
                case "plain-state" -> new IllegalStateException(SECRET_DETAIL);
                case "plain-argument" -> new IllegalArgumentException(SECRET_DETAIL);
                default -> new UnsupportedOperationException(SECRET_DETAIL);
            };
        }
    }

    @BeforeEach
    void signInAsActiveUser() {
        UUID userId = UUID.randomUUID();
        User user = mock(User.class);
        when(user.getId()).thenReturn(userId);
        when(user.isActive()).thenReturn(true);
        when(jwtService.isTokenValid("good-token")).thenReturn(true);
        when(jwtService.extractUserId("good-token")).thenReturn(userId);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
    }

    private org.springframework.test.web.servlet.ResultActions call(String kind) throws Exception {
        return mockMvc.perform(get("/api/test-invitation-errors/" + kind).header("Authorization", BEARER));
    }

    @Test
    void unverifiedActorIs403EmailNotVerified() throws Exception {
        call("email-not-verified")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));
    }

    @Test
    void expiredInvitationIs410() throws Exception {
        call("expired")
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.code").value("INVITATION_EXPIRED"));
    }

    @Test
    void closedInvitationIs409NotPending() throws Exception {
        call("not-pending")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVITATION_NOT_PENDING"));
    }

    @Test
    void resendTooSoonIs429WithRetryAfterInWholeSeconds() throws Exception {
        call("resend-1h")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "3600"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    @Test
    void retryAfterIsRoundedUpNeverDown() throws Exception {
        call("resend-fraction").andExpect(header().string("Retry-After", "3600"));
        call("resend-tiny").andExpect(header().string("Retry-After", "1"));
    }

    @Test
    void declineCooldownIs429WithItsOwnRetryAfter() throws Exception {
        call("cooldown-90m")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "5400"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    @Test
    void pendingLimitIs409() throws Exception {
        call("limit").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVITATION_LIMIT_REACHED"));
    }

    @Test
    void duplicatePendingInvitationIs409() throws Exception {
        call("already-pending").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVITATION_ALREADY_PENDING"));
    }

    @Test
    void alreadyAMemberIs409() throws Exception {
        call("already-member").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_MEMBER"));
    }

    @Test
    void inviterNoLongerAuthorizedIs409() throws Exception {
        call("inviter").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVITER_NO_LONGER_AUTHORIZED"));
    }

    @Test
    void aSuspendedMembershipIs403() throws Exception {
        call("suspended").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEMBERSHIP_SUSPENDED"))
                .andExpect(content().string(not(containsString(SECRET_DETAIL))));
    }

    @Test
    void responsesNeverCarryTheExceptionMessage() throws Exception {
        for (String kind : new String[] {"expired", "not-pending", "resend-1h", "cooldown-90m", "limit",
                "already-pending", "already-member", "inviter", "suspended"}) {
            call(kind).andExpect(content().string(not(containsString(SECRET_DETAIL))));
        }
    }

    @Test
    void unexpectedExceptionsAreStillAGeneric500NotAnInvitationError() throws Exception {
        for (String kind : new String[] {"plain-state", "plain-argument", "unknown-kind"}) {
            call(kind)
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.message").value("Internal server error"))
                    .andExpect(jsonPath("$.code").doesNotExist())
                    .andExpect(content().string(not(containsString(SECRET_DETAIL))));
        }
    }

    @Test
    void theExistingVerificationHandlerStillAnswersItsOwnException() throws Exception {
        call("email-already-verified")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_VERIFIED"));
    }

    @Test
    void invitationErrorsNeedASignedInUser() throws Exception {
        mockMvc.perform(get("/api/test-invitation-errors/expired"))
                .andExpect(status().isUnauthorized());
    }
}
