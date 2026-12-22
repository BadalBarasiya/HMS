package com.hotelmanagement.email;

/** No way to deliver email is configured. A kind of send failure, so callers treat it exactly like one. */
public class EmailDeliveryUnavailableException extends EmailSendException {

    public EmailDeliveryUnavailableException() {
        super("No email delivery is configured", null);
    }
}
