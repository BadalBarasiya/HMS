package com.hotelmanagement.auth.verification;

/** The signed-in user must verify their email address before doing this (for example inviting others). */
public class EmailNotVerifiedException extends RuntimeException {
    public EmailNotVerifiedException() {
        super("Verify your email address to continue");
    }
}
