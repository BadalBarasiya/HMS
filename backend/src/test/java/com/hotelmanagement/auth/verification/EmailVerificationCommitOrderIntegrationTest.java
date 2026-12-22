package com.hotelmanagement.auth.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.auth.AuthController;
import com.hotelmanagement.auth.dto.RegisterRequest;
import com.hotelmanagement.testsupport.FakeEmailSender;
import com.hotelmanagement.testsupport.RequireTestDatabase;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Proves, against PostgreSQL, that registration is COMMITTED before the verification email is sent.
 *
 * <p>This test is deliberately NOT @Transactional: a test transaction would hide the question. At the moment the
 * fake sender is called, it asks the database over its own connection (outside any transaction, so it can only
 * see committed rows) whether the new user and its token exist.
 *
 * <p>It therefore leaves up to two users and one audit event in hotel_management_test (audit events cannot be
 * deleted by design, and they reference the user). Emails are unique per run, so reruns never collide. Token
 * rows are removed again at the end.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest
@Import(EmailVerificationIntegrationTest.TestBeans.class)
class EmailVerificationCommitOrderIntegrationTest {

    @Autowired AuthController controller;
    @Autowired FakeEmailSender sender;
    @Autowired JdbcTemplate jdbc;

    @Test
    void theUserAndTheTokenAreAlreadyCommittedWhenTheEmailIsSent() {
        String email = "commit-order-" + UUID.randomUUID() + "@example.com";
        sender.clear();
        List<Integer> usersVisibleAtSendTime = new ArrayList<>();
        List<Integer> tokensVisibleAtSendTime = new ArrayList<>();
        sender.beforeSend(message -> {
            usersVisibleAtSendTime.add(jdbc.queryForObject(
                    "select count(*) from users where email = ?", Integer.class, email));
            tokensVisibleAtSendTime.add(jdbc.queryForObject(
                    "select count(*) from email_verification_tokens t join users u on u.id = t.user_id where u.email = ?",
                    Integer.class, email));
        });

        try {
            controller.register(new RegisterRequest("Commit Order", email, "a-long-test-password"));

            assertEquals(1, sender.sent().size());
            assertEquals(email, sender.last().to());
            assertEquals(List.of(1), usersVisibleAtSendTime, "user must be committed before the email is sent");
            assertEquals(List.of(1), tokensVisibleAtSendTime, "token must be committed before the email is sent");
            assertTrue(sender.last().textBody().contains("token="));
        } finally {
            sender.clear();
            jdbc.update("delete from email_verification_tokens where user_id in (select id from users where email = ?)", email);
        }
    }

    @Test
    void aMailServerFailureDuringRegistrationLeavesTheUserCreated() {
        String email = "commit-order-" + UUID.randomUUID() + "@example.com";
        sender.clear();
        sender.failFromNowOn(true);

        try {
            controller.register(new RegisterRequest("Mail Down", email, "a-long-test-password"));   // must not throw

            assertEquals(1, jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, email));
            assertEquals(0, jdbc.queryForObject(
                    "select count(*) from email_verification_tokens t join users u on u.id = t.user_id where u.email = ?",
                    Integer.class, email), "the token of the failed send must be gone");
        } finally {
            sender.clear();
        }
    }
}
