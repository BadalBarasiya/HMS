package com.hotelmanagement.auth.verification;

import com.hotelmanagement.common.TimingPolicy;
import com.hotelmanagement.user.User;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * A single-use proof that someone controls a mailbox. Stores only the hash of the token, the exact email
 * address it was sent to, and its lifecycle timestamps. It is usable until it expires, is used, or is
 * revoked (for example when a newer token is issued). Time is always passed in; expiry is inclusive.
 */
@Entity
@Table(name = "email_verification_tokens")
public class EmailVerificationToken {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected EmailVerificationToken() {}

    private EmailVerificationToken(User user, String tokenHash, Instant now) {
        this.id = UUID.randomUUID();
        this.user = user;
        this.email = user.getEmail().trim().toLowerCase(Locale.ROOT);
        this.tokenHash = tokenHash;
        this.createdAt = now;
        this.expiresAt = now.plus(TimingPolicy.EMAIL_VERIFICATION_TOKEN_EXPIRY);
    }

    /** Records a newly issued token for the user's current email. {@code tokenHash} is the SHA-256 hex. */
    public static EmailVerificationToken issue(User user, String tokenHash, Instant now) {
        Objects.requireNonNull(user, "user");
        Objects.requireNonNull(tokenHash, "tokenHash");
        Objects.requireNonNull(now, "now");
        if (!tokenHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("tokenHash must be 64 lowercase hex characters");
        }
        return new EmailVerificationToken(user, tokenHash, now);
    }

    /** True if the token has not been used or revoked and its expiry has not been reached. */
    public boolean isUsable(Instant now) {
        Objects.requireNonNull(now, "now");
        return usedAt == null && revokedAt == null && now.isBefore(expiresAt);
    }

    /** True if the token was issued for exactly this address (compared case-insensitively). */
    public boolean matchesEmail(String currentEmail) {
        return currentEmail != null && email.equals(currentEmail.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Consumes the token. Fails with the same generic exception for every unusable case.
     *
     * @throws InvalidVerificationTokenException if it is expired, used or revoked
     */
    public void markUsed(Instant now) {
        if (!isUsable(now)) {
            throw new InvalidVerificationTokenException();
        }
        this.usedAt = now;
    }

    /** Revokes an outstanding token (for example when a newer one is issued). Does nothing once it is closed. */
    public void revoke(Instant now) {
        Objects.requireNonNull(now, "now");
        if (usedAt == null && revokedAt == null) {
            this.revokedAt = now;
        }
    }

    public UUID getId() { return id; }
    public User getUser() { return user; }
    public String getEmail() { return email; }
    public String getTokenHash() { return tokenHash; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getUsedAt() { return usedAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
