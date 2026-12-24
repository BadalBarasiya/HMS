package com.hotelmanagement.invitation;

import com.hotelmanagement.user.User;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The invited user's side. No endpoint takes a user id, an organization id or a request body: the signed-in user
 * is the only actor and the organization is read from the invitation itself, so nobody can read or decide another
 * user's invitation (those are answered "not found", exactly like an unknown id).
 */
@RestController
@RequestMapping("/api/invitations")
public class ReceivedInvitationController {

    private final InvitationService service;

    public ReceivedInvitationController(InvitationService service) {
        this.service = service;
    }

    /** 200 with the caller's invitations that can still be accepted (pending, not expired), newest first. */
    @GetMapping
    public ResponseEntity<List<ReceivedInvitationView>> mine(@AuthenticationPrincipal User user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.listReceived(user.getId()));
    }

    /**
     * 200 with {@link InvitationDecisionView}: the new (or reactivated) ACTIVE membership. Errors: 403
     * EMAIL_NOT_VERIFIED or MEMBERSHIP_SUSPENDED, 404, 409 (INVITATION_NOT_PENDING, ALREADY_MEMBER,
     * INVITER_NO_LONGER_AUTHORIZED), 410 INVITATION_EXPIRED.
     */
    @PostMapping("/{invitationId}/accept")
    public ResponseEntity<InvitationDecisionView> accept(
            @AuthenticationPrincipal User user, @PathVariable UUID invitationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.accept(user.getId(), invitationId));
    }

    /** 200 with {@link InvitationDecisionView} (no membership). Errors: 404, 409 INVITATION_NOT_PENDING, 410 INVITATION_EXPIRED. */
    @PostMapping("/{invitationId}/decline")
    public ResponseEntity<InvitationDecisionView> decline(
            @AuthenticationPrincipal User user, @PathVariable UUID invitationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.decline(user.getId(), invitationId));
    }
}
