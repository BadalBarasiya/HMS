package com.hotelmanagement.auth.verification;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailVerificationTokenRepository extends JpaRepository<EmailVerificationToken, UUID> {

    /** Looks a token up by the SHA-256 hash of what the user presented; the plain token is never stored. */
    Optional<EmailVerificationToken> findByTokenHash(String tokenHash);

    /** Tokens that have been neither used nor revoked, to revoke when a newer one is issued. */
    List<EmailVerificationToken> findByUserIdAndUsedAtIsNullAndRevokedAtIsNull(UUID userId);

    /** The user's most recent token, for the hourly resend limit. */
    Optional<EmailVerificationToken> findFirstByUserIdOrderByCreatedAtDesc(UUID userId);

    /** How many tokens were issued to the user since {@code since}, for the daily limit. */
    long countByUserIdAndCreatedAtAfter(UUID userId, Instant since);

    /** The oldest token issued since {@code since}: when it ages out of the window, one more email is allowed. */
    Optional<EmailVerificationToken> findFirstByUserIdAndCreatedAtAfterOrderByCreatedAtAsc(UUID userId, Instant since);

    /**
     * Consumes a token in one atomic statement: it succeeds (returns 1) for exactly one caller, and only while the
     * token is unused, unrevoked and not yet expired. Expiry is decided by the database's wall clock, not the
     * application's and not the transaction's start time: the token is dead once
     * {@code expires_at <= clock_timestamp()}, so at the exact expiry instant it is already invalid.
     *
     * <p>{@code clock_timestamp()} (unlike CURRENT_TIMESTAMP, which is frozen at transaction start) is evaluated when
     * the statement runs. If this row is locked by another transaction, PostgreSQL waits, then re-checks the WHERE
     * clause against the row's newest version, calling clock_timestamp() again, so a wait that crosses the expiry
     * instant (or a concurrent revoke or use) is caught. {@code used_at} is stamped with the wall clock as well.
     * The caller also holds the user's row lock, so these waits are short and ordered.
     */
    @Modifying(flushAutomatically = true)
    @Query(nativeQuery = true, value = "update email_verification_tokens set used_at = clock_timestamp() "
            + "where id = :id and used_at is null and revoked_at is null and expires_at > clock_timestamp()")
    int markUsedIfUsable(@Param("id") UUID id);
}
