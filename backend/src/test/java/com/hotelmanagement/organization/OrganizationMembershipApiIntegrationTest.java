package com.hotelmanagement.organization;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end membership API test. Runs only when RUN_POSTGRES_TESTS=true and refuses to run
 * against any database other than hotel_management_test, so the development database is never touched.
 */
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrganizationMembershipApiIntegrationTest {

    private static final String REQUIRED_TEST_DATABASE = "hotel_management_test";
    private static final String PASSWORD = "TestPassword123";

    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;

    @Test
    void membershipLifecycleEnforcesRolesTenantScopeAndLastOwnerRule() throws Exception {
        assertEquals(REQUIRED_TEST_DATABASE,
                jdbc.queryForObject("select current_database()", String.class),
                "Membership integration tests must run against the dedicated test database");

        String ownerEmail = uniqueEmail("owner");
        String inviteeEmail = uniqueEmail("invitee");
        String outsiderEmail = uniqueEmail("outsider");
        String ownerToken = registerAndLogin(ownerEmail);
        String inviteeToken = registerAndLogin(inviteeEmail);
        String outsiderToken = registerAndLogin(outsiderEmail);

        UUID orgId = UUID.fromString(json(send(HttpMethod.POST, "/api/organizations", ownerToken,
                Map.of("name", "Membership Group"))).get("id").asText());
        String base = "/api/organizations/" + orgId + "/memberships";
        String ownerMembershipId = membershipIdWithRole(base, ownerToken, "ORGANIZATION_OWNER");

        // 1. Owner adds the invitee as a member.
        ResponseEntity<String> added = send(HttpMethod.POST, base, ownerToken,
                Map.of("email", inviteeEmail, "role", "ORGANIZATION_MEMBER"));
        assertEquals(HttpStatus.CREATED, added.getStatusCode(), added.getBody());
        String inviteeMembershipId = json(added).get("id").asText();

        // 2. Adding the same user twice is a conflict.
        assertEquals(HttpStatus.CONFLICT, send(HttpMethod.POST, base, ownerToken,
                Map.of("email", inviteeEmail, "role", "ORGANIZATION_MEMBER")).getStatusCode());

        // 3. Plain members can read the list but cannot add anyone.
        assertEquals(HttpStatus.OK, send(HttpMethod.GET, base, inviteeToken, null).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.POST, base, inviteeToken,
                Map.of("email", outsiderEmail, "role", "ORGANIZATION_MEMBER")).getStatusCode());

        // 4. A user outside the organization gets 404 and learns nothing about its memberships.
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, base, outsiderToken, null).getStatusCode());

        // 5. Owner promotes the invitee to admin. The admin can add a member but cannot assign owner.
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/" + inviteeMembershipId + "/role", ownerToken,
                Map.of("role", "ORGANIZATION_ADMIN")).getStatusCode());
        ResponseEntity<String> outsiderAdded = send(HttpMethod.POST, base, inviteeToken,
                Map.of("email", outsiderEmail, "role", "ORGANIZATION_MEMBER"));
        assertEquals(HttpStatus.CREATED, outsiderAdded.getStatusCode(), outsiderAdded.getBody());
        String outsiderMembershipId = json(outsiderAdded).get("id").asText();
        assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.POST, base, inviteeToken,
                Map.of("email", ownerEmail, "role", "ORGANIZATION_OWNER")).getStatusCode());

        // 6. An admin cannot change an owner's role.
        assertEquals(HttpStatus.FORBIDDEN, send(HttpMethod.PUT, base + "/" + ownerMembershipId + "/role",
                inviteeToken, Map.of("role", "ORGANIZATION_MEMBER")).getStatusCode());

        // 7. The only active owner cannot demote or deactivate themselves.
        assertEquals(HttpStatus.CONFLICT, send(HttpMethod.PUT, base + "/" + ownerMembershipId + "/role",
                ownerToken, Map.of("role", "ORGANIZATION_ADMIN")).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, send(HttpMethod.PUT, base + "/" + ownerMembershipId + "/status",
                ownerToken, Map.of("status", "INACTIVE")).getStatusCode());

        // 8. Once a second owner exists, the first owner can step down.
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/" + inviteeMembershipId + "/role", ownerToken,
                Map.of("role", "ORGANIZATION_OWNER")).getStatusCode());
        ResponseEntity<String> stepDown = send(HttpMethod.PUT, base + "/" + ownerMembershipId + "/role",
                ownerToken, Map.of("role", "ORGANIZATION_ADMIN"));
        assertEquals(HttpStatus.OK, stepDown.getStatusCode(), stepDown.getBody());

        // 9. A deactivated membership loses access to the organization.
        assertEquals(HttpStatus.OK, send(HttpMethod.PUT, base + "/" + ownerMembershipId + "/status", inviteeToken,
                Map.of("status", "INACTIVE")).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, base, ownerToken, null).getStatusCode());

        // 10. Only ACTIVE and INACTIVE can be set through the status endpoint.
        assertEquals(HttpStatus.BAD_REQUEST, send(HttpMethod.PUT, base + "/" + outsiderMembershipId + "/status",
                inviteeToken, Map.of("status", "SUSPENDED")).getStatusCode());

        // 11. Membership ids are scoped to their organization: another tenant cannot address this one.
        UUID otherOrgId = UUID.fromString(json(send(HttpMethod.POST, "/api/organizations", outsiderToken,
                Map.of("name", "Other Group"))).get("id").asText());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET,
                "/api/organizations/" + otherOrgId + "/memberships/" + inviteeMembershipId,
                outsiderToken, null).getStatusCode());

        // 12. Owner removes a member; the removed user loses access.
        assertEquals(HttpStatus.NO_CONTENT, send(HttpMethod.DELETE, base + "/" + outsiderMembershipId,
                inviteeToken, null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, send(HttpMethod.GET, base, outsiderToken, null).getStatusCode());
    }

    // ----- helpers -----------------------------------------------------------------------------

    private String uniqueEmail(String prefix) {
        return "membership-" + prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private String registerAndLogin(String email) throws Exception {
        ResponseEntity<String> registered = http.postForEntity("/api/auth/register",
                Map.of("name", "Membership Tester", "email", email, "password", PASSWORD), String.class);
        assertEquals(HttpStatus.CREATED, registered.getStatusCode(), registered.getBody());

        ResponseEntity<String> login = http.postForEntity("/api/auth/login",
                Map.of("email", email, "password", PASSWORD), String.class);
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

    private String membershipIdWithRole(String base, String token, String role) throws Exception {
        JsonNode list = json(send(HttpMethod.GET, base, token, null));
        for (JsonNode membership : list) {
            if (role.equals(membership.get("role").asText())) {
                return membership.get("id").asText();
            }
        }
        throw new AssertionError("No membership with role " + role);
    }
}
