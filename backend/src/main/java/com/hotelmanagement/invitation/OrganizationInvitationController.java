package com.hotelmanagement.invitation;

import com.hotelmanagement.user.User;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The organization's side of invitations (owners and admins). The acting user is ALWAYS the authenticated
 * principal and the organization ALWAYS the path variable; every rule (roles, tenant scope, verification, limits)
 * lives in {@link InvitationService}. Responses are never cached because they contain email addresses.
 */
@RestController
@RequestMapping("/api/organizations/{organizationId}/invitations")
public class OrganizationInvitationController {

    private final InvitationService service;

    public OrganizationInvitationController(InvitationService service) {
        this.service = service;
    }

    /** 201 with {@code {invitation, notificationSent}} and a Location header. */
    @PostMapping
    public ResponseEntity<InvitationOutcome> create(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId,
            @Valid @RequestBody CreateInvitationRequest request) {
        InvitationOutcome outcome = service.create(actor.getId(), organizationId, request.email(), request.role());
        URI location = URI.create("/api/organizations/" + organizationId + "/invitations/" + outcome.invitation().id());
        return ResponseEntity.created(location).cacheControl(CacheControl.noStore()).body(outcome);
    }

    /** 200 with the invitations newest first; {@code ?status=} keeps only that EFFECTIVE status. */
    @GetMapping
    public ResponseEntity<List<InvitationView>> list(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId,
            @RequestParam(name = "status", required = false) InvitationStatus status) {
        return noStore(service.list(actor.getId(), organizationId, status));
    }

    @GetMapping("/{invitationId}")
    public ResponseEntity<InvitationView> get(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId,
            @PathVariable UUID invitationId) {
        return noStore(service.get(actor.getId(), organizationId, invitationId));
    }

    /** 200 with {@code {invitation, notificationSent}}. */
    @PostMapping("/{invitationId}/resend")
    public ResponseEntity<InvitationOutcome> resend(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId,
            @PathVariable UUID invitationId) {
        return noStore(service.resend(actor.getId(), organizationId, invitationId));
    }

    /** 200 with the cancelled invitation. */
    @PostMapping("/{invitationId}/cancel")
    public ResponseEntity<InvitationView> cancel(
            @AuthenticationPrincipal User actor,
            @PathVariable UUID organizationId,
            @PathVariable UUID invitationId) {
        return noStore(service.cancel(actor.getId(), organizationId, invitationId));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
