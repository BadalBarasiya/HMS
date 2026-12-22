package com.hotelmanagement.email;

/** The mail server refused or could not be reached. The message never contains the recipient or the body. */
public class EmailSendException extends RuntimeException {

    public EmailSendException(String message, Throwable cause) {
        super(message, cause);
    }
}
