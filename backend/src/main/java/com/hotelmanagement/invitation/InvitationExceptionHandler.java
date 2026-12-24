package com.hotelmanagement.invitation;

import com.hotelmanagement.auth.verification.EmailNotVerifiedException;
import com.hotelmanagement.common.ApiError;
import java.time.Duration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns the invitation exceptions into the standard {@link ApiError} body with a stable {@code code}.
 *
 * <p>Each handler names one exact exception class. Nothing here catches {@link IllegalStateException} or
 * {@link IllegalArgumentException} in general, so an unexpected programming error still reaches the
 * catch-all in ApiExceptionHandler and is reported as a plain 500, never as a misleading invitation error.
 * Messages are fixed here rather than taken from the exception, so no internal detail can leak.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class InvitationExceptionHandler {

    @ExceptionHandler(EmailNotVerifiedException.class)
    public ResponseEntity<ApiError> handleEmailNotVerified(EmailNotVerifiedException exception) {
        return error(HttpStatus.FORBIDDEN, "Verify your email address to continue", "EMAIL_NOT_VERIFIED");
    }

    @ExceptionHandler(InvitationExpiredException.class)
    public ResponseEntity<ApiError> handleExpired(InvitationExpiredException exception) {
        return error(HttpStatus.GONE, "This invitation has expired", "INVITATION_EXPIRED");
    }

    @ExceptionHandler(InvitationNotPendingException.class)
    public ResponseEntity<ApiError> handleNotPending(InvitationNotPendingException exception) {
        return error(HttpStatus.CONFLICT, "This invitation is no longer pending", "INVITATION_NOT_PENDING");
    }

    @ExceptionHandler(InvitationResendTooSoonException.class)
    public ResponseEntity<ApiError> handleResendTooSoon(InvitationResendTooSoonException exception) {
        return rateLimited("This invitation was sent too recently. Try again later.", exception.getRetryAfter());
    }

    @ExceptionHandler(DeclineCooldownException.class)
    public ResponseEntity<ApiError> handleDeclineCooldown(DeclineCooldownException exception) {
        return rateLimited("This user declined an invitation recently. Try again later.", exception.getRetryAfter());
    }

    @ExceptionHandler(InvitationLimitReachedException.class)
    public ResponseEntity<ApiError> handleLimitReached(InvitationLimitReachedException exception) {
        return error(HttpStatus.CONFLICT,
                "This organization has reached its limit of pending invitations", "INVITATION_LIMIT_REACHED");
    }

    @ExceptionHandler(InvitationAlreadyPendingException.class)
    public ResponseEntity<ApiError> handleAlreadyPending(InvitationAlreadyPendingException exception) {
        return error(HttpStatus.CONFLICT,
                "This user already has a pending invitation to this organization", "INVITATION_ALREADY_PENDING");
    }

    @ExceptionHandler(AlreadyMemberException.class)
    public ResponseEntity<ApiError> handleAlreadyMember(AlreadyMemberException exception) {
        return error(HttpStatus.CONFLICT, "This user is already a member of this organization", "ALREADY_MEMBER");
    }

    @ExceptionHandler(InviterNoLongerAuthorizedException.class)
    public ResponseEntity<ApiError> handleInviterNoLongerAuthorized(InviterNoLongerAuthorizedException exception) {
        return error(HttpStatus.CONFLICT,
                "The person who sent this invitation is no longer allowed to invite", "INVITER_NO_LONGER_AUTHORIZED");
    }

    @ExceptionHandler(MembershipSuspendedException.class)
    public ResponseEntity<ApiError> handleMembershipSuspended(MembershipSuspendedException exception) {
        return error(HttpStatus.FORBIDDEN,
                "Your membership in this organization is suspended", "MEMBERSHIP_SUSPENDED");
    }

    private static ResponseEntity<ApiError> rateLimited(String message, Duration retryAfter) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds(retryAfter)))
                .body(ApiError.of(HttpStatus.TOO_MANY_REQUESTS, message, "RATE_LIMITED"));
    }

    /** Whole seconds, rounded UP (a client that waits exactly this long is not refused again), at least 1. */
    static long retryAfterSeconds(Duration retryAfter) {
        return Math.max(1, (retryAfter.toMillis() + 999) / 1000);
    }

    private static ResponseEntity<ApiError> error(HttpStatus status, String message, String code) {
        return ResponseEntity.status(status).body(ApiError.of(status, message, code));
    }
}
