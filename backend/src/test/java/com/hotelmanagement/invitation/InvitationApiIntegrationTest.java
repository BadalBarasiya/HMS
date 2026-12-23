package com.hotelmanagement.invitation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelmanagement.testsupport.FakeEmailSender;
import com.hotelmanagement.testsupport.RequireTestDatabase;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The invitation API end to end over real HTTP, real security, the real service and PostgreSQL, with a fake mail
 * sender. Runs only when RUN_POSTGRES_TESTS=true and refuses any database but hotel_management_test.
 *
 * <p>Like the membership API test, it commits its data (uniquely named users and organizations); the audit
 * events it causes are append-only and stay in the test database.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(InvitationServiceIntegrationTest.TestBeans.class)
class InvitationApiIntegrationTest {

    private static final String PASSWORD = "TestPassword123";

    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired FakeEmailSender sender;

    @Test
    void invitationLifecycleOverHttpEnforcesRolesTenantScopeAndTheErrorFormat() throws Exception {
        assertEquals("hotel_management_test", jdbc.queryForObject("select current_database()", String.class),
                "Invitation API tests must run against the dedicated test database");
        sender.clear();

        String ownerEmail = email("owner"), adminEmail = email("admin"), plainEmail = email("plain"),
                inviteeEmail = email("invitee"), invitee2Email = email("invitee2"), outsiderEmail = email("outsider"),
                unverifiedEmail = email("unverified");
        for (String address : new String[] {ownerEmail, adminEmail, plainEmail, inviteeEmail, invitee2Email, outsiderEmail, unverifiedEmail}) {
            register(address);
        }
        for (String address : new String[] {ownerEmail, adminEmail, plainEmail, inviteeEmail, invitee2Email, outsiderEmail}) {
            jdbc.update("update users set email_verified = true where email = ?", address);   // unverifiedEmail stays unverified
        }
        String owner = login(ownerEmail), admin = login(adminEmail), plain = login(plainEmail), invitee = login(inviteeEmail),
                outsider = login(outsiderEmail), unverified = login(unverifiedEmail);
        UUID ownerId = userId(ownerEmail);

        String orgId = json(send(HttpMethod.POST, "/api/organizations", owner, Map.of("name", "Invitation API Org"))).get("id").asText();
        String base = "/api/organizations/" + orgId + "/invitations";
        send(HttpMethod.POST, "/api/organizations/" + orgId + "/memberships", owner, Map.of("email", adminEmail, "role", "ORGANIZATION_ADMIN"));
        send(HttpMethod.POST, "/api/organizations/" + orgId + "/memberships", owner, Map.of("email", plainEmail, "role", "ORGANIZATION_MEMBER"));

        // 1. Authentication is required everywhere.
        assertEquals(HttpStatus.UNAUTHORIZED, http.getForEntity(base, String.class).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, http.getForEntity("/api/invitations", String.class).getStatusCode());

        // 2. The owner invites; a forged actor id in the body is ignored.
        UUID outsiderId = userId(outsiderEmail);
        ResponseEntity<String> created = send(HttpMethod.POST, base, owner, Map.of(
                "email", inviteeEmail, "role", "ORGANIZATION_MEMBER", "actorId", outsiderId.toString(), "invitedByUserId", outsiderId.toString()));
        assertEquals(HttpStatus.CREATED, created.getStatusCode(), created.getBody());
        JsonNode body = json(created);
        assertTrue(body.get("notificationSent").asBoolean());
        JsonNode invitation = body.get("invitation");
        String invitationId = invitation.get("id").asText();
        assertEquals("PENDING", invitation.get("status").asText());
        assertEquals(ownerId.toString(), invitation.get("invitedBy").get("id").asText());
        assertEquals(inviteeEmail, invitation.get("invitedEmail").asText());
        assertEquals(15, invitation.size());
        assertEquals(base + "/" + invitationId, created.getHeaders().getLocation().getPath());
        assertEquals(inviteeEmail, sender.last().to());

        // 3. A second live invitation for the same person is a 409.
        ResponseEntity<String> duplicate = send(HttpMethod.POST, base, owner, Map.of("email", inviteeEmail, "role", "ORGANIZATION_MEMBER"));
        assertEquals(HttpStatus.CONFLICT, duplicate.getStatusCode());
        assertEquals("INVITATION_ALREADY_PENDING", json(duplicate).get("code").asText());

        // 4. Roles: an admin may invite a member but not an admin; a plain member and an outsider may not invite.
        assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.POST, base, admin, Map.of("email", invitee2Email, "role", "ORGANIZATION_ADMIN")).getStatusCode());
        assertEquals(HttpStatus.CREATED, send(HttpMethod.POST, base, admin, Map.of("email", invitee2Email, "role", "ORGANIZATION_MEMBER")).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.POST, base, plain, Map.of("email", email("nobody"), "role", "ORGANIZATION_MEMBER")).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.POST, base, outsider, Map.of("email", inviteeEmail, "role", "ORGANIZATION_MEMBER")).getStatusCode());

        // 5. An unverified inviter is refused with the EMAIL_NOT_VERIFIED code.
        String unverifiedOrg = json(send(HttpMethod.POST, "/api/organizations", unverified, Map.of("name", "Unverified Org"))).get("id").asText();
        ResponseEntity<String> notVerified = send(HttpMethod.POST, "/api/organizations/" + unverifiedOrg + "/invitations", unverified,
                Map.of("email", inviteeEmail, "role", "ORGANIZATION_MEMBER"));
        assertEquals(HttpStatus.FORBIDDEN, notVerified.getStatusCode());
        assertEquals("EMAIL_NOT_VERIFIED", json(notVerified).get("code").asText());

        // 6. Validation uses the standard 400 format.
        ResponseEntity<String> invalid = send(HttpMethod.POST, base, owner, Map.of("email", "not-an-email", "role", "ORGANIZATION_MEMBER"));
        assertEquals(HttpStatus.BAD_REQUEST, invalid.getStatusCode());
        assertEquals(400, json(invalid).get("status").asInt());
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.POST, base, owner, Map.of("email", inviteeEmail, "role", "ORGANIZATION_MANAGER")).getStatusCode());

        // 7. List and filter.
        assertEquals(2, json(send(HttpMethod.GET, base, owner, null)).size());
        assertEquals(2, json(send(HttpMethod.GET, base + "?status=PENDING", admin, null)).size());
        assertEquals(0, json(send(HttpMethod.GET, base + "?status=CANCELLED", owner, null)).size());
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.GET, base + "?status=bogus", owner, null).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.GET, base, plain, null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, base, outsider, null).getStatusCode());

        // 8. Tenant isolation: another organization's invitation is invisible through this organization's URL.
        String otherOrg = json(send(HttpMethod.POST, "/api/organizations", outsider, Map.of("name", "Other API Org"))).get("id").asText();
        ResponseEntity<String> foreignCreated = send(HttpMethod.POST, "/api/organizations/" + otherOrg + "/invitations", outsider,
                Map.of("email", inviteeEmail, "role", "ORGANIZATION_MEMBER"));
        assertEquals(HttpStatus.CREATED, foreignCreated.getStatusCode(), foreignCreated.getBody());
        String foreignId = json(foreignCreated).get("invitation").get("id").asText();
        assertEquals(HttpStatus.OK, send(HttpMethod.GET, base + "/" + invitationId, owner, null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, base + "/" + foreignId, owner, null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.POST, base + "/" + foreignId + "/resend", owner, null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.POST, base + "/" + foreignId + "/cancel", owner, null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, "/api/organizations/" + otherOrg + "/invitations/" + invitationId, outsider, null).getStatusCode());

        // 9. Resend: too soon is a 429 with Retry-After; after an hour it works and reports notificationSent.
        ResponseEntity<String> tooSoon = send(HttpMethod.POST, base + "/" + invitationId + "/resend", owner, null);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, tooSoon.getStatusCode());
        assertNotNull(tooSoon.getHeaders().getFirst("Retry-After"));
        assertEquals("RATE_LIMITED", json(tooSoon).get("code").asText());

        age(invitationId);
        ResponseEntity<String> resent = send(HttpMethod.POST, base + "/" + invitationId + "/resend", owner, null);
        assertEquals(HttpStatus.OK, resent.getStatusCode(), resent.getBody());
        assertTrue(json(resent).get("notificationSent").asBoolean());
        assertEquals(2, json(resent).get("invitation").get("sendCount").asInt());

        age(invitationId);
        sender.failFromNowOn(true);
        ResponseEntity<String> resentWithoutMail = send(HttpMethod.POST, base + "/" + invitationId + "/resend", owner, null);
        sender.failFromNowOn(false);
        assertEquals(HttpStatus.OK, resentWithoutMail.getStatusCode());
        assertFalse(json(resentWithoutMail).get("notificationSent").asBoolean());
        assertEquals(3, json(resentWithoutMail).get("invitation").get("sendCount").asInt());

        // 10. The invitee sees only their own live invitations, in the reduced shape.
        JsonNode mine = json(send(HttpMethod.GET, "/api/invitations", invitee, null));
        assertEquals(2, mine.size(), mine.toString());         // this organization's and the other organization's
        for (JsonNode received : mine) {
            assertEquals(7, received.size());
            assertFalse(received.has("invitedEmail"));
        }
        assertEquals(0, json(send(HttpMethod.GET, "/api/invitations", owner, null)).size());

        // 11. Cancel: the real user is recorded, and a second cancel is a 409.
        ResponseEntity<String> cancelled = send(HttpMethod.POST, base + "/" + invitationId + "/cancel", admin, null);
        assertEquals(HttpStatus.OK, cancelled.getStatusCode(), cancelled.getBody());
        assertEquals("CANCELLED", json(cancelled).get("status").asText());
        assertEquals(userId(adminEmail).toString(), json(cancelled).get("cancelledBy").get("id").asText());
        assertFalse(json(cancelled).get("cancelledBySystem").asBoolean());
        ResponseEntity<String> again = send(HttpMethod.POST, base + "/" + invitationId + "/cancel", owner, null);
        assertEquals(HttpStatus.CONFLICT, again.getStatusCode());
        assertEquals("INVITATION_NOT_PENDING", json(again).get("code").asText());
        assertEquals(1, json(send(HttpMethod.GET, "/api/invitations", invitee, null)).size(), "the cancelled invitation is no longer offered");
        assertEquals(1, json(send(HttpMethod.GET, base + "?status=CANCELLED", owner, null)).size());
    }

    // ---- helpers ----

    private void age(String invitationId) {
        jdbc.update("update organization_invitations set created_at = created_at - interval '2 hours', "
                + "last_sent_at = last_sent_at - interval '2 hours', expires_at = expires_at - interval '2 hours', "
                + "updated_at = updated_at - interval '2 hours' where id = ?::uuid", invitationId);
    }

    private UUID userId(String email) {
        return jdbc.queryForObject("select id from users where email = ?", UUID.class, email);
    }

    private static String email(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private void register(String email) {
        ResponseEntity<String> registered = http.postForEntity("/api/auth/register",
                Map.of("name", "Invitation Tester", "email", email, "password", PASSWORD), String.class);
        assertEquals(HttpStatus.CREATED, registered.getStatusCode(), registered.getBody());
    }

    private String login(String email) throws Exception {
        ResponseEntity<String> login = http.postForEntity("/api/auth/login", Map.of("email", email, "password", PASSWORD), String.class);
        assertEquals(HttpStatus.OK, login.getStatusCode(), login.getBody());
        return json(login).get("accessToken").asText();
    }

    private ResponseEntity<String> send(HttpMethod method, String path, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    private JsonNode json(ResponseEntity<String> response) throws Exception {
        return objectMapper.readTree(response.getBody());
    }
}
