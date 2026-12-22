
package com.hotelmanagement.organization;

import com.hotelmanagement.testsupport.RequireTestDatabase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@RequireTestDatabase
@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresIntegrationTest {

    @Autowired
    TestRestTemplate http;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void migrationAndOrganizationHotelWorkflow() throws Exception {

        String email = "integration-" + UUID.randomUUID()
                + "@example.com";
        String password = "TestPassword123";

        // 1. Register test user
        ResponseEntity<String> registerResponse = http.postForEntity(
                "/api/auth/register",
                Map.of(
                        "name", "Integration Tester",
                        "email", email,
                        "password", password
                ),
                String.class
        );

        assertEquals(
                HttpStatus.CREATED,
                registerResponse.getStatusCode(),
                "Registration failed: " + registerResponse.getBody()
        );

        // 2. Login
        ResponseEntity<String> loginResponse = http.postForEntity(
                "/api/auth/login",
                Map.of(
                        "email", email,
                        "password", password
                ),
                String.class
        );

        assertEquals(
                HttpStatus.OK,
                loginResponse.getStatusCode(),
                "Login failed: " + loginResponse.getBody()
        );

        JsonNode loginJson = objectMapper.readTree(
                loginResponse.getBody()
        );

        String accessToken = loginJson.get("accessToken").asText();

        assertNotNull(accessToken);
        assertFalse(accessToken.isBlank());

        // 3. Prepare authenticated headers
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        headers.setContentType(MediaType.APPLICATION_JSON);

        // 4. Create organization
        HttpEntity<Map<String, String>> organizationRequest =
                new HttpEntity<>(
                        Map.of("name", "Integration Group"),
                        headers
                );

        ResponseEntity<String> organizationResponse =
                http.postForEntity(
                        "/api/organizations",
                        organizationRequest,
                        String.class
                );

        assertEquals(
                HttpStatus.CREATED,
                organizationResponse.getStatusCode()
        );

        JsonNode organizationJson = objectMapper.readTree(
                organizationResponse.getBody()
        );

        UUID organizationId = UUID.fromString(
                organizationJson.get("id").asText()
        );

        // 5. Create hotel
        HttpEntity<Map<String, String>> hotelRequest =
                new HttpEntity<>(
                        Map.of("name", "Integration Hotel"),
                        headers
                );

        ResponseEntity<String> hotelResponse =
                http.postForEntity(
                        "/api/organizations/" + organizationId + "/hotels",
                        hotelRequest,
                        String.class
                );

        assertEquals(
                HttpStatus.CREATED,
                hotelResponse.getStatusCode()
        );

        JsonNode hotelJson = objectMapper.readTree(
                hotelResponse.getBody()
        );

        UUID hotelId = UUID.fromString(
                hotelJson.get("id").asText()
        );

        // 6. Verify database records
        Integer organizationCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM organizations WHERE id = ?",
                Integer.class,
                organizationId
        );

        Integer hotelCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM hotels WHERE id = ? AND organization_id = ?",
                Integer.class,
                hotelId,
                organizationId
        );

        assertEquals(1, organizationCount);
        assertEquals(1, hotelCount);

        System.out.println("Organization ID: " + organizationId);
        System.out.println("Database: "
                + jdbc.queryForObject(
                "SELECT current_database()",
                String.class
        ));
    }
}
