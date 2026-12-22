package com.hotelmanagement.email;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.hotelmanagement.testsupport.RequireTestDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The whole application starts with no SMTP server. With development logging off, delivery is honestly unavailable.
 * The mail auto-configuration is excluded, so the result does not depend on SPRING_MAIL_HOST being set on the machine.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.mail.MailSenderAutoConfiguration",
        "app.mail.log-links=false"})
class NoSmtpWiringIntegrationTest {

    @Autowired EmailSender emailSender;

    @Test
    void theApplicationStartsAndDeliveryIsHonestlyUnavailable() {
        assertInstanceOf(UnavailableEmailSender.class, emailSender);
    }
}
