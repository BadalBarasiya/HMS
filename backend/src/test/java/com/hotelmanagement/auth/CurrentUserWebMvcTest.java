package com.hotelmanagement.auth;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hotelmanagement.auth.verification.EmailVerificationService;
import com.hotelmanagement.config.SecurityConfig;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** GET /api/auth/me: only the signed-in user's own four fields. No database; the JWT filter runs for real. */
@WebMvcTest(controllers = AuthController.class)
@Import({SecurityConfig.class, RestAuthenticationEntryPoint.class})
class CurrentUserWebMvcTest {

    private static final String BEARER = "Bearer good-token";
    private static final String PASSWORD_HASH = "$2a$10$thisIsAFakeBcryptHashUsedOnlyInThisTest";

    @Autowired MockMvc mockMvc;

    @MockitoBean JwtService jwtService;
    @MockitoBean UserRepository userRepository;
    @MockitoBean AuthService authService;
    @MockitoBean LoginService loginService;
    @MockitoBean EmailVerificationService verificationService;

    private User user;

    @BeforeEach
    void signInAs() {
        user = new User("Asha Patel", "asha@example.com", PASSWORD_HASH);
        signIn(user);
    }

    private void signIn(User signedIn) {
        when(jwtService.isTokenValid("good-token")).thenReturn(true);
        when(jwtService.extractUserId("good-token")).thenReturn(signedIn.getId());
        when(userRepository.findById(signedIn.getId())).thenReturn(Optional.of(signedIn));
    }

    @Test
    void withoutALoginTheAnswerIs401() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(not(containsString("asha@example.com"))));
    }

    @Test
    void anInvalidTokenIs401() throws Exception {
        when(jwtService.isTokenValid("bad-token")).thenReturn(false);

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer bad-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aTokenForAnUnknownOrInactiveUserIs401() throws Exception {
        UUID ghost = UUID.randomUUID();
        when(jwtService.isTokenValid("ghost-token")).thenReturn(true);
        when(jwtService.extractUserId("ghost-token")).thenReturn(ghost);
        when(userRepository.findById(ghost)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer ghost-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anUnverifiedUserSeesTheirOwnDetails() throws Exception {
        mockMvc.perform(get("/api/auth/me").header("Authorization", BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId().toString()))
                .andExpect(jsonPath("$.name").value("Asha Patel"))
                .andExpect(jsonPath("$.email").value("asha@example.com"))
                .andExpect(jsonPath("$.emailVerified").value(false));
    }

    @Test
    void aVerifiedUserIsShownAsVerified() throws Exception {
        user.markEmailVerified(Instant.now());

        mockMvc.perform(get("/api/auth/me").header("Authorization", BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId().toString()))
                .andExpect(jsonPath("$.emailVerified").value(true));
    }

    @Test
    void theBodyHasExactlyTheFourFieldsAndNothingSensitive() throws Exception {
        mockMvc.perform(get("/api/auth/me").header("Authorization", BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", aMapWithSize(4)))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.active").doesNotExist())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(jsonPath("$.createdAt").doesNotExist())
                .andExpect(jsonPath("$.updatedAt").doesNotExist())
                .andExpect(content().string(not(containsString(PASSWORD_HASH))))
                .andExpect(content().string(not(containsString("good-token"))));
    }

    @Test
    void aQueryParameterCannotChangeWhoIsReturned() throws Exception {
        User other = new User("Someone Else", "other@example.com", PASSWORD_HASH);
        when(userRepository.findById(other.getId())).thenReturn(Optional.of(other));

        mockMvc.perform(get("/api/auth/me")
                        .param("id", other.getId().toString())
                        .param("userId", other.getId().toString())
                        .param("email", "other@example.com")
                        .header("Authorization", BEARER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId().toString()))
                .andExpect(jsonPath("$.email").value("asha@example.com"));

        verify(userRepository, never()).findById(other.getId());
    }

    @Test
    void theResponseMustNotBeCached() throws Exception {
        mockMvc.perform(get("/api/auth/me").header("Authorization", BEARER))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
    }
}
