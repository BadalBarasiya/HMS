package com.hotelmanagement.email;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;

/** Which sender the application ends up with, and that none of them ever pretends to deliver. */
class EmailSenderSelectionTest {

    private static final EmailMessage MESSAGE =
            new EmailMessage("someone@example.com", "Verify your email address", "link: https://x/verify-email?token=SECRET");

    @Test
    void withSmtpTheRealSenderIsUsedEvenIfDevelopmentLoggingIsOn() {
        EmailSender sender = EmailConfig.choose(mock(JavaMailSender.class), "no-reply@example.com", true);

        assertInstanceOf(SmtpEmailSender.class, sender);
        assertEquals("smtp", sender.channel());
    }

    @Test
    void withoutSmtpAndWithoutDevelopmentLoggingDeliveryIsUnavailable() {
        EmailSender sender = EmailConfig.choose(null, "no-reply@example.com", false);

        assertInstanceOf(UnavailableEmailSender.class, sender);
        assertEquals("none", sender.channel());
    }

    @Test
    void withoutSmtpDevelopmentLoggingIsAnExplicitOptIn() {
        EmailSender sender = EmailConfig.choose(null, "no-reply@example.com", true);

        assertInstanceOf(DevelopmentLogEmailSender.class, sender);
        assertEquals("development-log", sender.channel());
    }

    @Test
    void theUnavailableSenderNeverReturnsNormally() {
        EmailSender sender = new UnavailableEmailSender();

        EmailDeliveryUnavailableException failure =
                assertThrows(EmailDeliveryUnavailableException.class, () -> sender.send(MESSAGE));

        assertInstanceOf(EmailSendException.class, failure);
    }

    @Test
    void theUnavailableSenderFailureRevealsNeitherTheRecipientNorTheLink() {
        EmailDeliveryUnavailableException failure = assertThrows(EmailDeliveryUnavailableException.class,
                () -> new UnavailableEmailSender().send(MESSAGE));

        assertFalse(failure.getMessage().contains("someone@example.com"));
        assertFalse(failure.getMessage().contains("SECRET"));
        assertTrue(failure.getCause() == null);
    }

    @Test
    void theMessageNeverPrintsItsBodyOrRecipient() {
        String text = MESSAGE.toString();

        assertFalse(text.contains("SECRET"));
        assertFalse(text.contains("someone@example.com"));
    }

    @Test
    void theDevelopmentSenderReturnsNormallyBecauseItWasExplicitlyEnabled() {
        new DevelopmentLogEmailSender().send(MESSAGE);      // must not throw
    }
}
