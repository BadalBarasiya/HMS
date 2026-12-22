package com.hotelmanagement.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Development-only delivery, switched on explicitly with {@code app.mail.log-links=true} when there is no SMTP
 * server: the whole message, including the secret link, is written to the log so a developer can copy it.
 * Never enable it in production. The audit log records the channel as "development-log".
 */
public class DevelopmentLogEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(DevelopmentLogEmailSender.class);

    @Override
    public void send(EmailMessage message) {
        log.warn("DEVELOPMENT email delivery (not real mail) to {} | {} | {}",
                message.to(), message.subject(), message.textBody());
    }

    @Override
    public String channel() {
        return "development-log";
    }
}
