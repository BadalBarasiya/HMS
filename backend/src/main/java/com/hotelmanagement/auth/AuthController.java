
package com.hotelmanagement.auth;

import com.hotelmanagement.auth.dto.CurrentUserResponse;
import com.hotelmanagement.auth.dto.RegisterRequest;
import com.hotelmanagement.auth.dto.VerifyEmailRequest;
import com.hotelmanagement.auth.verification.EmailVerificationService;
import com.hotelmanagement.user.User;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.hotelmanagement.auth.dto.LoginRequest;
import com.hotelmanagement.auth.dto.LoginResponse;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final LoginService loginService;
    private final EmailVerificationService emailVerificationService;

    public AuthController(
            AuthService authService,
            LoginService loginService,
            EmailVerificationService emailVerificationService
    ) {
        this.authService = authService;
        this.loginService = loginService;
        this.emailVerificationService = emailVerificationService;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthService.RegistrationResult> register(
            @Valid @RequestBody RegisterRequest request) {

        AuthService.RegistrationResult result =
                authService.register(request);

        // After the registration transaction has committed. A mail problem never fails the registration.
        emailVerificationService.sendAfterRegistration(result.id());

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(result);
    }

    /** Public: the token in the body is the proof. Every failure is the same 400. */
    @PostMapping("/verify-email")
    public ResponseEntity<Void> verifyEmail(@Valid @RequestBody VerifyEmailRequest request) {
        emailVerificationService.verify(request.token());
        return ResponseEntity.noContent().build();
    }

    /** Signed-in users only: sends a new link to the user's own address (never to an address from the request). */
    @PostMapping("/resend-verification")
    public ResponseEntity<Void> resendVerification(@AuthenticationPrincipal User user) {
        emailVerificationService.requestVerification(user.getId());
        return ResponseEntity.accepted().build();
    }

    /**
     * The signed-in user's own account details. The user comes only from the authenticated principal;
     * nothing in the URL, query or body can select another user. Never cached.
     */
    @GetMapping("/me")
    public ResponseEntity<CurrentUserResponse> me(@AuthenticationPrincipal User user) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(CurrentUserResponse.from(user));
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request) {

        LoginResponse response = loginService.login(request);

        return ResponseEntity.ok(response);
    }
}
