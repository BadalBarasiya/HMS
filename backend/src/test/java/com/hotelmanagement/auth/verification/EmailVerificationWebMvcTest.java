package com.hotelmanagement.auth.verification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import com.hotelmanagement.auth.AuthController;
import com.hotelmanagement.auth.AuthService;
import com.hotelmanagement.auth.JwtService;
import com.hotelmanagement.auth.LoginService;
import com.hotelmanagement.auth.RestAuthenticationEntryPoint;
import com.hotelmanagement.config.SecurityConfig;
import com.hotelmanagement.email.EmailSendException;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Endpoints, security rules and error bodies of email verification. No database, no mail server. */
@WebMvcTest(controllers = AuthController.class)
@Import({SecurityConfig.class, RestAuthenticationEntryPoint.class})
class EmailVerificationWebMvcTest {

    private static final String BEARER = "Bearer good-token";

    @Autowired MockMvc mockMvc;

    @MockitoBean JwtService jwtService;
    @MockitoBean UserRepository userRepository;
    @MockitoBean AuthService authService;
    @MockitoBean LoginService loginService;
    @MockitoBean EmailVerificationService verificationService;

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

    // ---- POST /api/auth/verify-email (public) ----

    @Test
    void verifyEmailNeedsNoLoginAndAnswers204() throws Exception {
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"abc\"}"))
                .andExpect(status().isNoContent());

        verify(verificationService).verify("abc");
    }

    @Test
    void anyBadTokenIsTheSameGeneric400() throws Exception {
        doThrow(new InvalidVerificationTokenException()).when(verificationService).verify("bad");

        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"bad\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_TOKEN"))
                .andExpect(jsonPath("$.message").value("Invalid or expired verification token"));
    }

    @Test
    void aMissingOrBlankTokenIs400AndNeverReachesTheService() throws Exception {
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"  \"}"))
                .andExpect(status().isBadRequest());

        org.mockito.Mockito.verifyNoInteractions(verificationService);
    }

    @Test
    void verifyEmailIsOpenOnlyForPost() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/auth/verify-email"))
                .andExpect(status().isUnauthorized());
    }

    // ---- POST /api/auth/resend-verification (signed in) ----

    @Test
    void resendNeedsALogin() throws Exception {
        mockMvc.perform(post("/api/auth/resend-verification"))
                .andExpect(status().isUnauthorized());

        org.mockito.Mockito.verifyNoInteractions(verificationService);
    }

    @Test
    void resendSendsToTheSignedInUserOnly() throws Exception {
        mockMvc.perform(post("/api/auth/resend-verification")
                        .header("Authorization", BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isAccepted());

        // Whatever the body says, the user comes from the token.
        verify(verificationService).requestVerification(userId);
    }

    @Test
    void resendWhenRateLimitedIs429WithRetryAfter() throws Exception {
        doThrow(new RateLimitExceededException("Too many verification emails requested. Try again later.",
                Duration.ofMinutes(50) .plusMillis(1))).when(verificationService).requestVerification(any());

        mockMvc.perform(post("/api/auth/resend-verification").header("Authorization", BEARER))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "3001"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.status").value(429));
    }

    @Test
    void resendWhenAlreadyVerifiedIs409() throws Exception {
        doThrow(new EmailAlreadyVerifiedException()).when(verificationService).requestVerification(any());

        mockMvc.perform(post("/api/auth/resend-verification").header("Authorization", BEARER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_VERIFIED"));
    }

    @Test
    void resendWhenTheMailServerFailsIs503WithoutDetails() throws Exception {
        doThrow(new EmailSendException("smtp.internal.example refused ada@example.com", null))
                .when(verificationService).requestVerification(any());

        mockMvc.perform(post("/api/auth/resend-verification").header("Authorization", BEARER))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EMAIL_SEND_FAILED"))
                .andExpect(jsonPath("$.message", not(containsString("smtp"))))
                .andExpect(jsonPath("$.message", not(containsString("example.com"))));
    }

    // ---- registration ----

    @Test
    void registrationSendsTheVerificationEmailAfterCreatingTheUser() throws Exception {
        UUID newUserId = UUID.randomUUID();
        when(authService.register(any())).thenReturn(
                new AuthService.RegistrationResult(newUserId, "Ada", "ada@example.com"));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ada\",\"email\":\"ada@example.com\",\"password\":\"long-enough-pw\"}"))
                .andExpect(status().isCreated());

        // The user is created (and its transaction committed, see RegistrationTransactionOrderTest) first.
        org.mockito.InOrder order = inOrder(authService, verificationService);
        order.verify(authService).register(any());
        order.verify(verificationService).sendAfterRegistration(newUserId);
    }
}
