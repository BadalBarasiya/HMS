
package com.hotelmanagement.auth;

import com.hotelmanagement.auth.dto.LoginRequest;
import com.hotelmanagement.auth.dto.LoginResponse;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class LoginService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    /** Checked when the email is unknown, so an unknown email costs about as long as a wrong password. */
    private final String unknownUserHash;

    public LoginService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.unknownUserHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    public LoginResponse login(LoginRequest request) {

        String email = request.email()
                .trim()
                .toLowerCase(Locale.ROOT);

        Optional<User> found = userRepository.findByEmail(email);

        // Always check a password hash, then fail the same way for an unknown email,
        // an inactive account and a wrong password.
        String hashToCheck = found
                .map(User::getPasswordHash)
                .orElse(unknownUserHash);
        boolean passwordMatches = passwordEncoder.matches(request.password(), hashToCheck);

        if (found.isEmpty() || !found.get().isActive() || !passwordMatches) {
            throw new InvalidCredentialsException();
        }

        User user = found.get();

        String token = jwtService.generateToken(
                user.getId(),
                user.getEmail()
        );

        return new LoginResponse(
                token,
                "Bearer",
                900
        );
    }
}
