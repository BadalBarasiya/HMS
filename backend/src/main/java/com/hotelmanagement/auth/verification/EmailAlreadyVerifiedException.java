package com.hotelmanagement.auth.verification;

/** The signed-in user's email is already verified, so there is nothing to send. */
public class EmailAlreadyVerifiedException extends RuntimeException {
    public EmailAlreadyVerifiedException() {
        super("Email is already verified");
    }
}
