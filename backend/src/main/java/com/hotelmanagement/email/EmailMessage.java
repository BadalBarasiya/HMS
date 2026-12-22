package com.hotelmanagement.email;

/** A plain-text email. The body may contain a secret link, so it must never be logged by default. */
public record EmailMessage(String to, String subject, String textBody) {

    @Override
    public String toString() {
        return "EmailMessage[subject=" + subject + "]";
    }
}
