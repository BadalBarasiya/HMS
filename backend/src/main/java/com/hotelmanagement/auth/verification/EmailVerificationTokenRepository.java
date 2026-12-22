package com.hotelmanagement.auth.verification;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationToken, UUID> {

    /** Looks a token up by the SHA-256 hash of what the user presented; the plain token is never stored. */
    Optional<EmailVerificationToken> findByTokenHash(String tokenHash);

    /** Tokens that have been neither used nor revoked, to revoke when a newer one is issued. */
    List<EmailVerificationToken> findByUserIdAndUsedAtIsNullAndRevokedAtIsNull(UUID userId);

    /** The user's most recent token, for the one-minute resend limit. */
    Optional<EmailVerificationToken> findFirstByUserIdOrderByCreatedAtDesc(UUID userId);

    /** How many tokens were issued to the user since {@code since}, for the daily limit. */
    long countByUserIdAndCreatedAtAfter(UUID userId, Instant since);
}
