
package com.hotelmanagement.auth;

import com.hotelmanagement.auth.dto.RegisterRequest;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public RegistrationResult register(RegisterRequest request) {

        String email = request.email()
                .trim()
                .toLowerCase(Locale.ROOT);

        if (userRepository.existsByEmail(email)) {
            throw new DuplicateEmailException(
                    "An account with this email already exists"
            );
        }

        String hashedPassword =
                passwordEncoder.encode(request.password());

        User user = new User(
                request.name().trim(),
                email,
                hashedPassword
        );

        User savedUser = userRepository.save(user);

        return new RegistrationResult(
                savedUser.getId(),
                savedUser.getName(),
                savedUser.getEmail()
        );
    }

    public record RegistrationResult(
            UUID id,
            String name,
            String email
    ) {}
}
