package com.hotelmanagement.invitation;

import com.hotelmanagement.user.User;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The invited user's side. Takes no user id: the list is always the signed-in user's own, so nobody can read
 * another user's invitations. Accept and decline are not part of this controller yet.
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
}
