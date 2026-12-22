package com.hotelmanagement.email;

/**
 * Sends an email. An implementation returns normally ONLY if the message was really handed to a delivery channel.
 * Anything else, including "no mail server is configured", must throw {@link EmailSendException}, because callers
 * treat a normal return as "delivered": they revoke older links and record the send.
 */
public interface EmailSender {

    void send(EmailMessage message);

    /** A short name for how messages leave the application, recorded in the audit log (never a secret). */
    String channel();
}
