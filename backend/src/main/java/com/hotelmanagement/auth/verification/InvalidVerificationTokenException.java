package com.hotelmanagement.auth.verification;

/**
 * The token cannot be used: unknown, expired, already used or revoked. Callers must show one generic
 * message for all of these so a caller learns nothing about which case applied.
 */
public class InvalidVerificationTokenException extends RuntimeException {
    public InvalidVerificationTokenException() {
        super("Invalid or expired verification token");
    }
}
