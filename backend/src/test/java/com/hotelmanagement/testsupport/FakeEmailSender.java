package com.hotelmanagement.testsupport;

import com.hotelmanagement.email.EmailMessage;
import com.hotelmanagement.email.EmailSendException;
import com.hotelmanagement.email.EmailSender;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Records emails instead of sending them, and can be told to fail. Tests never touch a mail server. */
public class FakeEmailSender implements EmailSender {

    private static final Pattern TOKEN_IN_LINK = Pattern.compile("[?&]token=([A-Za-z0-9_-]+)");

    private final List<EmailMessage> sent = new ArrayList<>();
    private boolean failing;
    private Consumer<EmailMessage> beforeSend;

    @Override
    public void send(EmailMessage message) {
        if (beforeSend != null) {
            beforeSend.accept(message);
        }
        if (failing) {
            throw new EmailSendException("fake failure", null);
        }
        sent.add(message);
    }

    /** Runs just before each send, for example to look at the database at the moment the email goes out. */
    public void beforeSend(Consumer<EmailMessage> action) {
        this.beforeSend = action;
    }

    @Override
    public String channel() {
        return "fake";
    }

    public void failFromNowOn(boolean failing) {
        this.failing = failing;
    }

    public List<EmailMessage> sent() {
        return List.copyOf(sent);
    }

    public EmailMessage last() {
        return sent.get(sent.size() - 1);
    }

    /** The plain token in the link of the most recent email, exactly what a user would click. */
    public String lastToken() {
        Matcher matcher = TOKEN_IN_LINK.matcher(last().textBody());
        if (!matcher.find()) {
            throw new IllegalStateException("No token link in the last email");
        }
        return matcher.group(1);
    }

    public void clear() {
        sent.clear();
        failing = false;
        beforeSend = null;
    }
}
