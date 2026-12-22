package com.hotelmanagement.auth.verification;

import com.hotelmanagement.audit.AuditAction;
import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.audit.AuditEventRepository;
import com.hotelmanagement.audit.AuditSubjectType;
import com.hotelmanagement.common.DatabaseTime;
import com.hotelmanagement.common.TimingPolicy;
import com.hotelmanagement.email.EmailMessage;
import com.hotelmanagement.email.EmailSendException;
import com.hotelmanagement.email.EmailSender;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Proves that a user controls their email address.
 *
 * <p>Sending: a token is created (and the rate limits checked) in one transaction, the email is sent OUTSIDE any
 * transaction, and only after a successful send are older tokens revoked. If the send fails, the new token is
 * deleted again, so a failed send neither locks the user out of their previous link nor uses up their quota.
 *
 * <p>Verifying: the presented token is hashed and consumed with one atomic UPDATE, so it works exactly once even
 * if two requests arrive together. Every failure looks the same to the caller.
 *
 * <p>Time: every decision about expiry or rate limits uses {@link DatabaseTime}, which in production is PostgreSQL's
 * wall clock, {@code clock_timestamp()}, NOT the transaction start time. It is always read AFTER the user's row
 * lock has been acquired, so waiting for the lock cannot make a timestamp stale. Token creation and expiry are
 * stamped from it, and the consume statement compares {@code expires_at > clock_timestamp()} in SQL, so the
 * database alone decides, at the moment the update actually runs.
 *
 * <p>Locking: every path that changes a user's tokens (request, after-send, verify) takes the user's row lock
 * FIRST and token rows second. One fixed order means two such requests can wait for each other but never deadlock.
 *
 * <p>Delivery: a send that throws, including "no mail server configured", counts as not delivered. The new token is
 * deleted, older tokens stay valid, nothing is audited, and the request does not count against the limits.
 */
@Service
public class EmailVerificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);

    private final UserRepository users;
    private final EmailVerificationTokenRepository tokens;
    private final AuditEventRepository audits;
    private final EmailSender emailSender;
    private final SecureTokens secureTokens;
    private final DatabaseTime databaseTime;
    private final String frontendBaseUrl;
    private final TransactionTemplate tx;

    public EmailVerificationService(
            UserRepository users,
            EmailVerificationTokenRepository tokens,
            AuditEventRepository audits,
            EmailSender emailSender,
            DatabaseTime databaseTime,
            PlatformTransactionManager transactionManager,
            @Value("${app.frontend-base-url:http://localhost:5173}") String frontendBaseUrl) {
        this.users = users;
        this.tokens = tokens;
        this.audits = audits;
        this.emailSender = emailSender;
        this.secureTokens = new SecureTokens();
        this.databaseTime = databaseTime;
        this.frontendBaseUrl = frontendBaseUrl.endsWith("/")
                ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1)
                : frontendBaseUrl;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** Result of creating a token, carried from the first transaction to the send. */
    private record Issued(UUID tokenId, String rawToken, String toEmail, String name, Duration mustWait) {

        static Issued refused(Duration mustWait) {
            return new Issued(null, null, null, null, mustWait);
        }
    }

    /**
     * Called right after registration. A problem here (mail server down, anything) must never undo the
     * registration, so it is logged and swallowed; the user can ask for another email later.
     */
    public void sendAfterRegistration(UUID userId) {
        try {
            requestVerification(userId);
        } catch (RuntimeException exception) {
            log.warn("Could not send the verification email after registration: {}", exception.getClass().getSimpleName());
        }
    }

    /**
     * Sends a new verification email to the user.
     *
     * @throws EmailAlreadyVerifiedException if the address is already verified
     * @throws RateLimitExceededException    if the hourly or daily limit is reached
     * @throws EmailSendException            if the mail server could not take the message
     */
    public void requestVerification(UUID userId) {
        Issued issued = tx.execute(status -> issueToken(userId));
        if (issued.mustWait() != null) {
            // Thrown outside the transaction: a refused request is a normal outcome, not a failed transaction.
            throw new RateLimitExceededException(
                    "Too many verification emails requested. Try again later.", issued.mustWait());
        }

        try {
            emailSender.send(new EmailMessage(
                    issued.toEmail(),
                    "Verify your email address",
                    body(issued.name(), linkFor(issued.rawToken()))));
        } catch (RuntimeException failure) {
            tx.executeWithoutResult(status -> tokens.deleteById(issued.tokenId()));
            throw failure instanceof EmailSendException
                    ? failure
                    : new EmailSendException("Could not send the verification email", null);
        }

        tx.executeWithoutResult(status -> afterSend(userId, issued));
    }

    private Issued issueToken(UUID userId) {
        // The row lock makes concurrent requests for one user take turns, so the limits cannot be raced.
        User user = users.findByIdForUpdate(userId)
                .orElseThrow(() -> new IllegalStateException("User not found"));
        if (user.isEmailVerified()) {
            throw new EmailAlreadyVerifiedException();
        }

        Instant now = databaseTime.now();
        Instant windowStart = VerificationSendPolicy.windowStart(now);
        Optional<Duration> wait = VerificationSendPolicy.waitRequired(
                now,
                tokens.findFirstByUserIdOrderByCreatedAtDesc(userId).map(EmailVerificationToken::getCreatedAt),
                tokens.countByUserIdAndCreatedAtAfter(userId, windowStart),
                tokens.findFirstByUserIdAndCreatedAtAfterOrderByCreatedAtAsc(userId, windowStart)
                        .map(EmailVerificationToken::getCreatedAt));
        if (wait.isPresent()) {
            return Issued.refused(wait.get());
        }

        String raw = secureTokens.generate();
        EmailVerificationToken token = tokens.saveAndFlush(
                EmailVerificationToken.issue(user, SecureTokens.sha256Hex(raw), now));
        return new Issued(token.getId(), raw, user.getEmail(), user.getName(), null);
    }

    private void afterSend(UUID userId, Issued issued) {
        // Same lock order as everywhere else: user row first, then token rows.
        users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalStateException("User not found"));
        Instant now = databaseTime.now();
        for (EmailVerificationToken old : tokens.findByUserIdAndUsedAtIsNullAndRevokedAtIsNull(userId)) {
            if (!old.getId().equals(issued.tokenId())) {
                old.revoke(now);
            }
        }
        // Records HOW it was delivered, so a development log "delivery" can never be mistaken for real mail.
        audits.save(AuditEvent.of(now, userId, AuditAction.VERIFICATION_EMAIL_SENT, null,
                AuditSubjectType.USER, userId, Map.of("channel", emailSender.channel())));
    }

    /**
     * Verifies the email address that a token was sent to.
     *
     * @throws InvalidVerificationTokenException for an unknown, expired, used or revoked token (always the same)
     */
    public void verify(String presentedToken) {
        if (presentedToken == null || presentedToken.isBlank()) {
            throw new InvalidVerificationTokenException();
        }
        String hash = SecureTokens.sha256Hex(presentedToken.trim());
        tx.executeWithoutResult(status -> consume(hash));
    }

    private void consume(String hash) {
        EmailVerificationToken token = tokens.findByTokenHash(hash)
                .orElseThrow(InvalidVerificationTokenException::new);
        UUID tokenId = token.getId();
        UUID userId = token.getUser().getId();

        // User row first (it may have to wait for another request). Only AFTER the lock is held does the consume
        // statement run, so the database's own clock is read after any waiting, never before it.
        User user = users.findByIdForUpdate(userId).orElseThrow(InvalidVerificationTokenException::new);
        // The token proves control of the address it was sent to. If the account's address is different now,
        // the token proves nothing about it.
        if (!token.matchesEmail(user.getEmail())) {
            throw new InvalidVerificationTokenException();
        }

        // Atomic and decided by the database wall clock: of two simultaneous requests with the same token, exactly
        // one gets 1 here, and a token that has reached its expiry instant gets 0. Throwing rolls everything back.
        if (tokens.markUsedIfUsable(tokenId) != 1) {
            throw new InvalidVerificationTokenException();
        }

        Instant now = databaseTime.now();
        user.markEmailVerified(now);

        for (EmailVerificationToken other : tokens.findByUserIdAndUsedAtIsNullAndRevokedAtIsNull(userId)) {
            other.revoke(now);
        }
        audits.save(AuditEvent.of(now, userId, AuditAction.EMAIL_VERIFIED, null,
                AuditSubjectType.USER, userId, Map.of()));
    }

    private String linkFor(String rawToken) {
        return frontendBaseUrl + "/verify-email?token=" + rawToken;
    }

    private static String body(String name, String link) {
        return "Hello " + name + ",\n\n"
                + "Please confirm your email address by opening this link:\n\n"
                + link + "\n\n"
                + "The link works once and expires in "
                + TimingPolicy.EMAIL_VERIFICATION_TOKEN_EXPIRY.toHours() + " hours.\n"
                + "If you did not create an account, you can ignore this message.\n";
    }
}
