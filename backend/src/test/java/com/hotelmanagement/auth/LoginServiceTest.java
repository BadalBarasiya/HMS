package com.hotelmanagement.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hotelmanagement.auth.dto.LoginRequest;
import com.hotelmanagement.auth.dto.LoginResponse;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class LoginServiceTest {

    private static final String UNKNOWN_HASH = "hash-for-unknown-emails";
    private static final String USER_HASH = "hash-of-the-real-password";

    private UserRepository userRepository;
    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private LoginService service;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        jwtService = mock(JwtService.class);
        when(passwordEncoder.encode(anyString())).thenReturn(UNKNOWN_HASH);
        service = new LoginService(userRepository, passwordEncoder, jwtService);
    }

    private User user(boolean active) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(UUID.randomUUID());
        when(user.getEmail()).thenReturn("guest@example.com");
        when(user.getPasswordHash()).thenReturn(USER_HASH);
        when(user.isActive()).thenReturn(active);
        return user;
    }

    private InvalidCredentialsException failureFor(String email, String password) {
        try {
            service.login(new LoginRequest(email, password));
        } catch (InvalidCredentialsException exception) {
            return exception;
        }
        throw new AssertionError("login unexpectedly succeeded");
    }

    @Test
    void unknownEmailAndWrongPasswordFailIdentically() {
        User activeUser = user(true);
        when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("guest@example.com")).thenReturn(Optional.of(activeUser));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        InvalidCredentialsException unknownEmail = failureFor("nobody@example.com", "whatever");
        InvalidCredentialsException wrongPassword = failureFor("guest@example.com", "wrong-password");

        assertThat(unknownEmail.getClass()).isEqualTo(wrongPassword.getClass());
        assertThat(unknownEmail.getMessage()).isEqualTo("Invalid email or password");
        assertThat(unknownEmail.getMessage()).isEqualTo(wrongPassword.getMessage());
        verify(jwtService, never()).generateToken(org.mockito.ArgumentMatchers.any(), anyString());
    }

    @Test
    void unknownEmailStillChecksAPasswordHash() {
        when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        failureFor("nobody@example.com", "whatever");

        // Same amount of hashing work as a wrong password, so response time does not reveal the email.
        verify(passwordEncoder, times(1)).matches("whatever", UNKNOWN_HASH);
    }

    @Test
    void inactiveAccountWithTheRightPasswordFailsTheSameWay() {
        User inactiveUser = user(false);
        when(userRepository.findByEmail("guest@example.com")).thenReturn(Optional.of(inactiveUser));
        when(passwordEncoder.matches("right-password", USER_HASH)).thenReturn(true);

        assertThat(failureFor("guest@example.com", "right-password").getMessage())
                .isEqualTo("Invalid email or password");
    }

    @Test
    void emailIsTrimmedAndLowercasedBeforeLookup() {
        User activeUser = user(true);
        when(userRepository.findByEmail("guest@example.com")).thenReturn(Optional.of(activeUser));
        when(passwordEncoder.matches("right-password", USER_HASH)).thenReturn(true);
        when(jwtService.generateToken(org.mockito.ArgumentMatchers.any(), anyString())).thenReturn("token-value");

        LoginResponse response = service.login(new LoginRequest("  Guest@Example.COM ", "right-password"));

        assertThat(response.accessToken()).isEqualTo("token-value");
        assertThat(response.tokenType()).isEqualTo("Bearer");
    }

    @Test
    void successfulLoginDoesNotThrow() {
        User activeUser = user(true);
        when(userRepository.findByEmail("guest@example.com")).thenReturn(Optional.of(activeUser));
        when(passwordEncoder.matches("right-password", USER_HASH)).thenReturn(true);
        when(jwtService.generateToken(org.mockito.ArgumentMatchers.any(), anyString())).thenReturn("token-value");

        assertThat(service.login(new LoginRequest("guest@example.com", "right-password")).accessToken())
                .isEqualTo("token-value");
        assertThatThrownBy(() -> service.login(new LoginRequest("guest@example.com", "x")))
                .isInstanceOf(InvalidCredentialsException.class);
    }
}
