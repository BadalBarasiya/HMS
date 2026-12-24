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
import org.junit.jupiter.api.BeforeEach;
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
 * POST /api/invitations/{id}/accept and /decline end to end over real HTTP, real security, the real service and
 * PostgreSQL, with a fake mail sender. Runs only when RUN_POSTGRES_TESTS=true and refuses any database but
 * hotel_management_test.
 *
 * <p>Like the other API tests it commits uniquely named users and organizations; the audit events it causes are
 * append-only and stay in the test database.
 */
@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(InvitationServiceIntegrationTest.TestBeans.class)
class InvitationDecisionApiIntegrationTest {

    private static final String PASSWORD = "TestPassword123";

    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired FakeEmailSender sender;

    private String ownerEmail;
    private String inviteeEmail;
    private String owner;
    private String invitee;
    private UUID inviteeId;
    private String orgId;
    private String base;

    @BeforeEach
    void ownerOrganizationAndVerifiedInvitee() throws Exception {
        assertEquals("hotel_management_test", jdbc.queryForObject("select current_database()", String.class),
                "Invitation API tests must run against the dedicated test database");
        sender.clear();
        ownerEmail = email("owner");
        inviteeEmail = email("invitee");
        owner = registerVerifiedAndLogin(ownerEmail);
        invitee = registerVerifiedAndLogin(inviteeEmail);
        inviteeId = userId(inviteeEmail);
        orgId = json(send(HttpMethod.POST, "/api/organizations", owner, Map.of("name", "Decision API Org " + UUID.randomUUID())))
                .get("id").asText();
        base = "/api/organizations/" + orgId + "/invitations";
    }

    // ---- accept ----

    @Test
    void acceptOverHttpCreatesTheMembershipAndEverythingElseFollows() throws Exception {
        String invitationId = invite(owner, inviteeEmail, "ORGANIZATION_ADMIN");
        assertEquals(1, json(send(HttpMethod.GET, "/api/invitations", invitee, null)).size());
        sender.clear();

        ResponseEntity<String> accepted = send(HttpMethod.POST, "/api/invitations/" + invitationId + "/accept", invitee, null);

        assertEquals(HttpStatus.OK, accepted.getStatusCode(), accepted.getBody());
        assertTrue(accepted.getHeaders().getCacheControl().contains("no-store"));
        JsonNode body = json(accepted);
        assertEquals(9, body.size(), body.toString());
        assertEquals(invitationId, body.get("invitationId").asText());
        assertEquals("ACCEPTED", body.get("status").asText());
        assertEquals(orgId, body.get("organizationId").asText());
        assertEquals("ORGANIZATION_ADMIN", body.get("role").asText());
        assertEquals("ACTIVE", body.get("membershipStatus").asText());
        assertFalse(body.get("reactivated").asBoolean());
        assertNotNull(body.get("membershipId").asText());
        assertNotNull(body.get("closedAt").asText());
        assertFalse(accepted.getBody().contains("@"), "no email address in the response");
        assertTrue(sender.sent().isEmpty(), "accepting sends no email");

        // The organization is now the invitee's, with the invited role, and the invitation is gone from their inbox.
        boolean listed = false;
        for (JsonNode organization : json(send(HttpMethod.GET, "/api/organizations", invitee, null))) {
            listed |= organization.get("id").asText().equals(orgId);
        }
        assertTrue(listed, "the organization must now be in the invitee's list");
        assertEquals(0, json(send(HttpMethod.GET, "/api/invitations", invitee, null)).size());
        JsonNode members = json(send(HttpMethod.GET, "/api/organizations/" + orgId + "/memberships", invitee, null));
        boolean found = false;
        for (JsonNode member : members) {
            if (member.get("userId").asText().equals(inviteeId.toString())) {
                found = true;
                assertEquals("ACTIVE", member.get("status").asText());
                assertEquals("ORGANIZATION_ADMIN", member.get("role").asText());
                assertEquals(body.get("membershipId").asText(), member.get("id").asText());
            }
        }
        assertTrue(found);

        // The managers' view agrees, and the closed invitation can no longer be changed by anyone.
        assertEquals("ACCEPTED", json(send(HttpMethod.GET, base + "/" + invitationId, owner, null)).get("status").asText());
        assertConflict(send(HttpMethod.POST, "/api/invitations/" + invitationId + "/accept", invitee, null), "INVITATION_NOT_PENDING");
        assertConflict(send(HttpMethod.POST, "/api/invitations/" + invitationId + "/decline", invitee, null), "INVITATION_NOT_PENDING");
        assertConflict(send(HttpMethod.POST, base + "/" + invitationId + "/cancel", owner, null), "INVITATION_NOT_PENDING");
    }

    @Test
    void anInactiveMembershipIsReactivatedInPlace() throws Exception {
        String first = invite(owner, inviteeEmail, "ORGANIZATION_MEMBER");
        String membershipId = json(send(HttpMethod.POST, "/api/invitations/" + first + "/accept", invitee, null)).get("membershipId").asText();
        jdbc.update("update organization_memberships set status = 'INACTIVE' where id = ?::uuid", membershipId);
        String second = invite(owner, inviteeEmail, "ORGANIZATION_ADMIN");

        ResponseEntity<String> accepted = send(HttpMethod.POST, "/api/invitations/" + second + "/accept", invitee, null);

        assertEquals(HttpStatus.OK, accepted.getStatusCode(), accepted.getBody());
        JsonNode body = json(accepted);
        assertTrue(body.get("reactivated").asBoolean());
        assertEquals(membershipId, body.get("membershipId").asText(), "the same membership row is reused");
        assertEquals("ORGANIZATION_ADMIN", body.get("role").asText());
        assertEquals(1, jdbc.queryForObject("select count(*) from organization_memberships where user_id = ? and organization_id = ?::uuid",
                Integer.class, inviteeId, orgId));
    }

    // ---- who may decide ----

    @Test
    void anAnonymousCallerAndAMalformedIdAreRefusedBeforeAnythingHappens() throws Exception {
        String invitationId = invite(owner, inviteeEmail, "ORGANIZATION_MEMBER");

        assertEquals(HttpStatus.UNAUTHORIZED, http.postForEntity("/api/invitations/" + invitationId + "/accept", null, String.class).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, http.postForEntity("/api/invitations/" + invitationId + "/decline", null, String.class).getStatusCode());
        ResponseEntity<String> malformed = send(HttpMethod.POST, "/api/invitations/not-a-uuid/accept", invitee, null);
        assertEquals(HttpStatus.BAD_REQUEST, malformed.getStatusCode());
        assertFalse(malformed.getBody().contains("not-a-uuid"));
        assertEquals("PENDING", statusOf(invitationId));
    }

    @Test
    void someoneElsesInvitationLooksExactlyLikeAnUnknownOneAndNothingChanges() throws Exception {
        String invitationId = invite(owner, inviteeEmail, "ORGANIZATION_MEMBER");
        String outsider = registerVerifiedAndLogin(email("outsider"));

        // A forged user id in the query and in the body must change nothing.
        ResponseEntity<String> theirs = send(HttpMethod.POST,
                "/api/invitations/" + invitationId + "/accept?userId=" + inviteeId, outsider,
                Map.of("userId", inviteeId.toString(), "actorId", inviteeId.toString()));
        ResponseEntity<String> unknown = send(HttpMethod.POST, "/api/invitations/" + UUID.randomUUID() + "/accept", outsider, null);
        ResponseEntity<String> declineTheirs = send(HttpMethod.POST, "/api/invitations/" + invitationId + "/decline", outsider, null);
        ResponseEntity<String> ownerTries = send(HttpMethod.POST, "/api/invitations/" + invitationId + "/accept", owner, null);

        assertEquals(HttpStatus.NOT_FOUND, theirs.getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, unknown.getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, declineTheirs.getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, ownerTries.getStatusCode(), "even the inviter cannot decide for the invitee");
        assertEquals(json(unknown).get("message").asText(), json(theirs).get("message").asText());
        assertEquals("PENDING", statusOf(invitationId));
        assertEquals(0, membershipCountOf(inviteeId));
    }

    @Test
    void anInviteeWhoseEmailIsNotVerifiedCannotAcceptButCanDecline() throws Exception {
        String invitationId = invite(owner, inviteeEmail, "ORGANIZATION_MEMBER");
        jdbc.update("update users set email_verified = false where id = ?", inviteeId);

        ResponseEntity<String> refused = send(HttpMethod.POST, "/api/invitations/" + invitationId + "/accept", invitee, null);
        assertEquals(HttpStatus.FORBIDDEN, refused.getStatusCode());
        assertEquals("EMAIL_NOT_VERIFIED", json(refused).get("code").asText());
        assertEquals("PENDING", statusOf(invitationId));
        assertEquals(0, membershipCountOf(inviteeId));

        ResponseEntity<String> declined = send(HttpMethod.POST, "/api/invitations/" + invitationId + "/decline", invitee, null);
        assertEquals(HttpStatus.OK, declined.getStatusCode(), declined.getBody());
        assertEquals("DECLINED", statusOf(invitationId));
    }

    // ---- state of the invitation, inviter and membership ----

    @Test
    void anExpiredInvitationIs410AndStaysExpired() throws Exception {
        String invitationId = invite(owner, inviteeEmail, "ORGANIZATION_MEMBER");
        jdbc.update("update organization_invitations set created_at = created_at - interval '8 days', "
                + "last_sent_at = last_sent_at - interval '8 days', expires_at = expires_at - interval '8 days', "
                + "updated_at = updated_at - interval '8 days' where id = ?::uuid", invitationId);

        ResponseEntity<String> expired = send(HttpMethod.POST, "/api/invitations/" + invitationId + "/accept", invitee, null);

        assertEquals(HttpStatus.GONE, expired.getStatusCode());
        assertEquals("INVITATION_EXPIRED", json(expired).get("code").asText());
        assertEquals("EXPIRED", statusOf(invitationId));
        assertEquals(0, membershipCountOf(inviteeId));
        ResponseEntity<String> again = send(HttpMethod.POST, "/api/invitations/" + invitationId + "/decline", invitee, null);
        assertEquals(HttpStatus.GONE, again.getStatusCode());
        assertEquals("EXPIRED", json(send(HttpMethod.GET, base + "/" + invitationId, owner, null)).get("status").asText());
    }

    @Test
    void ifTheInviterLostTheRightToInviteTheInvitationIsCancelledBySystemAndTheAcceptIs409() throws Exception {
        String adminEmail = email("admin");
        String admin = registerVerifiedAndLogin(adminEmail);
        assertEquals(HttpStatus.CREATED, send(HttpMethod.POST, "/api/organizations/" + orgId + "/memberships", owner,
                Map.of("email", adminEmail, "role", "ORGANIZATION_ADMIN")).getStatusCode());
        String invitationId = invite(admin, inviteeEmail, "ORGANIZATION_MEMBER");
        jdbc.update("update organization_memberships set status = 'INACTIVE' where user_id = ? and organization_id = ?::uuid",
                userId(adminEmail), orgId);

        ResponseEntity<String> refused = send(HttpMethod.POST, "/api/invitations/" + invitationId + "/accept", invitee, null);

        assertConflict(refused, "INVITER_NO_LONGER_AUTHORIZED");
        JsonNode stored = json(send(HttpMethod.GET, base + "/" + invitationId, owner, null));
        assertEquals("CANCELLED", stored.get("status").asText());
        assertTrue(stored.get("cancelledBySystem").asBoolean());
        assertEquals(0, membershipCountOf(inviteeId));
    }

    @Test
    void ifTheUserWasAddedDirectlyMeanwhileTheAcceptIs409AlreadyMember() throws Exception {
        String invitationId = invite(owner, inviteeEmail, "ORGANIZATION_ADMIN");
        assertEquals(HttpStatus.CREATED, send(HttpMethod.POST, "/api/organizations/" + orgId + "/memberships", owner,
                Map.of("email", inviteeEmail, "role", "ORGANIZATION_MEMBER")).getStatusCode());

        assertConflict(send(HttpMethod.POST, "/api/invitations/" + invitationId + "/accept", invitee, null), "ALREADY_MEMBER");

        assertEquals("CANCELLED", statusOf(invitationId));
        assertEquals("ORGANIZATION_MEMBER", jdbc.queryForObject(
                "select role from organization_memberships where user_id = ? and organization_id = ?::uuid",
                String.class, inviteeId, orgId), "the existing membership keeps its role");
    }

    @Test
    void aSuspendedMembershipIs403AndTheInvitationStaysPending() throws Exception {
        String invitationId = invite(owner, inviteeEmail, "ORGANIZATION_MEMBER");
        jdbc.update("insert into organization_memberships (id, user_id, organization_id, role, status, created_at, updated_at) "
                + "values (?, ?, ?::uuid, 'ORGANIZATION_MEMBER', 'SUSPENDED', now(), now())", UUID.randomUUID(), inviteeId, orgId);

        ResponseEntity<String> refused = send(HttpMethod.POST, "/api/invitations/" + invitationId + "/accept", invitee, null);

        assertEquals(HttpStatus.FORBIDDEN, refused.getStatusCode());
        assertEquals("MEMBERSHIP_SUSPENDED", json(refused).get("code").asText());
        assertEquals("PENDING", statusOf(invitationId));
        assertEquals("SUSPENDED", jdbc.queryForObject(
                "select status from organization_memberships where user_id = ? and organization_id = ?::uuid",
                String.class, inviteeId, orgId));
        assertEquals(1, json(send(HttpMethod.GET, "/api/invitations", invitee, null)).size());
    }

    // ---- decline ----

    @Test
    void declineOverHttpClosesTheInvitationWithoutAMembershipAndStartsTheCooldown() throws Exception {
        String invitationId = invite(owner, inviteeEmail, "ORGANIZATION_MEMBER");
        sender.clear();

        ResponseEntity<String> declined = send(HttpMethod.POST, "/api/invitations/" + invitationId + "/decline", invitee, null);

        assertEquals(HttpStatus.OK, declined.getStatusCode(), declined.getBody());
        assertTrue(declined.getHeaders().getCacheControl().contains("no-store"));
        JsonNode body = json(declined);
        assertEquals("DECLINED", body.get("status").asText());
        assertEquals(invitationId, body.get("invitationId").asText());
        assertEquals(orgId, body.get("organizationId").asText());
        assertFalse(body.has("membershipId") && !body.get("membershipId").isNull());
        assertFalse(body.get("reactivated").asBoolean());
        assertFalse(declined.getBody().contains("@"));
        assertTrue(sender.sent().isEmpty());
        assertEquals(0, membershipCountOf(inviteeId));
        assertEquals(0, json(send(HttpMethod.GET, "/api/invitations", invitee, null)).size());
        assertEquals("DECLINED", json(send(HttpMethod.GET, base + "/" + invitationId, owner, null)).get("status").asText());

        // Within the hour the organization cannot invite the same user again; afterwards it can.
        ResponseEntity<String> tooSoon = send(HttpMethod.POST, base, owner, Map.of("email", inviteeEmail, "role", "ORGANIZATION_MEMBER"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, tooSoon.getStatusCode());
        assertNotNull(tooSoon.getHeaders().getFirst("Retry-After"));
        assertEquals("RATE_LIMITED", json(tooSoon).get("code").asText());

        jdbc.update("update organization_invitations set closed_at = closed_at - interval '2 hours' where id = ?::uuid", invitationId);
        assertEquals(HttpStatus.CREATED, send(HttpMethod.POST, base, owner,
                Map.of("email", inviteeEmail, "role", "ORGANIZATION_MEMBER")).getStatusCode());
    }

    @Test
    void aSecondDeclineAndAnAcceptAfterDeclineAreBothStrict409s() throws Exception {
        String invitationId = invite(owner, inviteeEmail, "ORGANIZATION_MEMBER");
        assertEquals(HttpStatus.OK, send(HttpMethod.POST, "/api/invitations/" + invitationId + "/decline", invitee, null).getStatusCode());

        assertConflict(send(HttpMethod.POST, "/api/invitations/" + invitationId + "/decline", invitee, null), "INVITATION_NOT_PENDING");
        assertConflict(send(HttpMethod.POST, "/api/invitations/" + invitationId + "/accept", invitee, null), "INVITATION_NOT_PENDING");
        assertEquals(0, membershipCountOf(inviteeId));
    }

    // ---- helpers ----

    private void assertConflict(ResponseEntity<String> response, String code) throws Exception {
        assertEquals(HttpStatus.CONFLICT, response.getStatusCode(), response.getBody());
        assertEquals(code, json(response).get("code").asText());
    }

    private String invite(String actorToken, String targetEmail, String role) throws Exception {
        ResponseEntity<String> created = send(HttpMethod.POST, base, actorToken, Map.of("email", targetEmail, "role", role));
        assertEquals(HttpStatus.CREATED, created.getStatusCode(), created.getBody());
        return json(created).get("invitation").get("id").asText();
    }

    private String statusOf(String invitationId) {
        return jdbc.queryForObject("select status from organization_invitations where id = ?::uuid", String.class, invitationId);
    }

    private int membershipCountOf(UUID userId) {
        return jdbc.queryForObject("select count(*) from organization_memberships where user_id = ? and organization_id = ?::uuid",
                Integer.class, userId, orgId);
    }

    private UUID userId(String email) {
        return jdbc.queryForObject("select id from users where email = ?", UUID.class, email);
    }

    private static String email(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private String registerVerifiedAndLogin(String email) throws Exception {
        ResponseEntity<String> registered = http.postForEntity("/api/auth/register",
                Map.of("name", "Decision Tester", "email", email, "password", PASSWORD), String.class);
        assertEquals(HttpStatus.CREATED, registered.getStatusCode(), registered.getBody());
        jdbc.update("update users set email_verified = true where email = ?", email);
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
