package com.hotelmanagement.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Used when there is no SMTP server and development delivery is not enabled. The application starts normally,
 * but this sender never pretends: every send fails with {@link EmailDeliveryUnavailableException}, so no token
 * is kept, no older link is revoked, no send is audited and no quota is used.
 */
public class UnavailableEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(UnavailableEmailSender.class);

    @Override
    public void send(EmailMessage message) {
        log.warn("Email '{}' was NOT delivered: no SMTP server is configured and development delivery is off",
                message.subject());
        throw new EmailDeliveryUnavailableException();
    }

    @Override
    public String channel() {
        return "none";
    }
}
