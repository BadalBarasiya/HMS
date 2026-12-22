package com.hotelmanagement.auth.verification;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Generates and hashes single-use secrets such as email verification tokens.
 *
 * <p>A token is 32 random bytes (256 bits) from a cryptographically secure source, encoded URL-safe
 * without padding (43 characters). Only its SHA-256 hash is ever stored, so a database leak does not
 * reveal usable tokens. The plain token exists only in the email sent to the user and must never be
 * logged. Tokens are random, high-entropy secrets, so a plain SHA-256 is appropriate (unlike passwords).
 */
public final class SecureTokens {

    private static final int TOKEN_BYTES = 32;

    private final SecureRandom random;

    public SecureTokens() {
        this(new SecureRandom());
    }

    /** For tests that need a deterministic source. Production code uses the default constructor. */
    public SecureTokens(SecureRandom random) {
        this.random = Objects.requireNonNull(random, "random");
    }

    /** A new random token, to be emailed to the user. Store only {@link #sha256Hex(String)} of it. */
    public String generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Lowercase hexadecimal SHA-256 of the token (64 characters), the value stored in the database. */
    public static String sha256Hex(String token) {
        Objects.requireNonNull(token, "token");
        if (token.isBlank()) {
            throw new IllegalArgumentException("token must not be blank");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }
}
