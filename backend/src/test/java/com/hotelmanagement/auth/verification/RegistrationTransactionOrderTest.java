package com.hotelmanagement.auth.verification;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.auth.AuthController;
import com.hotelmanagement.auth.AuthService;
import com.hotelmanagement.auth.dto.RegisterRequest;
import java.lang.reflect.Method;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

/**
 * Guards the structure that makes "the registration is committed before the email goes out" true: the
 * transaction belongs to AuthService.register and ends when that method returns; the controller, which then
 * triggers the email, is not part of any transaction. (EmailVerificationCommitOrderIntegrationTest proves the
 * behaviour against PostgreSQL.)
 */
class RegistrationTransactionOrderTest {

    @Test
    void registerIsItsOwnTransaction() throws Exception {
        Method register = AuthService.class.getMethod("register", RegisterRequest.class);
        assertTrue(register.isAnnotationPresent(Transactional.class));
    }

    @Test
    void theControllerIsNotTransactionalSoTheEmailIsSentAfterCommit() {
        assertFalse(AuthController.class.isAnnotationPresent(Transactional.class));
        assertFalse(Arrays.stream(AuthController.class.getDeclaredMethods())
                .anyMatch(method -> method.isAnnotationPresent(Transactional.class)));
    }

    @Test
    void theVerificationServiceMethodsThatSendMailAreNotTransactionalThemselves() {
        assertFalse(EmailVerificationService.class.isAnnotationPresent(Transactional.class));
        assertFalse(Arrays.stream(EmailVerificationService.class.getDeclaredMethods())
                .anyMatch(method -> method.isAnnotationPresent(Transactional.class)));
    }
}
