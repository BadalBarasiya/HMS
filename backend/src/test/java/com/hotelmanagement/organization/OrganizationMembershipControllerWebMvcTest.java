package com.hotelmanagement.organization;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hotelmanagement.auth.JwtService;
import com.hotelmanagement.auth.RestAuthenticationEntryPoint;
import com.hotelmanagement.config.SecurityConfig;
import com.hotelmanagement.user.User;
import com.hotelmanagement.user.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

/** GET /api/organizations/{id}/memberships: the JSON contract (nine fields, name and email included) and its scoping. */
@WebMvcTest(controllers = OrganizationMembershipController.class)
@Import({SecurityConfig.class, RestAuthenticationEntryPoint.class})
class OrganizationMembershipControllerWebMvcTest {

    private static final Instant T0 = Instant.parse("2026-12-23T12:00:00Z");

    @Autowired MockMvc mockMvc;

    @MockitoBean JwtService jwtService;
    @MockitoBean UserRepository userRepository;
    @MockitoBean OrganizationMembershipService service;

    private User actor;
    private final UUID orgId = UUID.randomUUID();

    @BeforeEach
    void signIn() {
        actor = new User("Olivia Owner", "owner@example.com", "$2a$10$fakeHashOnlyForThisTest");
        when(jwtService.isTokenValid("good-token")).thenReturn(true);
        when(jwtService.extractUserId("good-token")).thenReturn(actor.getId());
        when(userRepository.findById(actor.getId())).thenReturn(Optional.of(actor));
    }

    private OrganizationMembershipView view(String name, String email, OrganizationRole role, MembershipStatus status) {
        return new OrganizationMembershipView(UUID.randomUUID(), UUID.randomUUID(), orgId, name, email, role, status, T0, T0);
    }

    @Test
    void theListHasExactlyNineFieldsIncludingNameAndEmail() throws Exception {
        when(service.list(actor.getId(), orgId)).thenReturn(List.of(
                view("Olivia Owner", "owner@example.com", OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE),
                view("Ivan Inactive", "ivan@example.com", OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.INACTIVE),
                view("Sara Suspended", "sara@example.com", OrganizationRole.ORGANIZATION_MEMBER, MembershipStatus.SUSPENDED),
                view("Ian Invited", "ian@example.com", OrganizationRole.ORGANIZATION_ADMIN, MembershipStatus.INVITED)));

        mockMvc.perform(get("/api/organizations/" + orgId + "/memberships").header("Authorization", "Bearer good-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[0]", aMapWithSize(9)))
                .andExpect(jsonPath("$[0].id").isNotEmpty())
                .andExpect(jsonPath("$[0].userId").isNotEmpty())
                .andExpect(jsonPath("$[0].organizationId").value(orgId.toString()))
                .andExpect(jsonPath("$[0].name").value("Olivia Owner"))
                .andExpect(jsonPath("$[0].email").value("owner@example.com"))
                .andExpect(jsonPath("$[0].role").value("ORGANIZATION_OWNER"))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].createdAt").value("2026-12-23T12:00:00Z"))
                .andExpect(jsonPath("$[0].updatedAt").value("2026-12-23T12:00:00Z"))
                .andExpect(jsonPath("$[1].status").value("INACTIVE"))
                .andExpect(jsonPath("$[2].status").value("SUSPENDED"))
                .andExpect(jsonPath("$[3].status").value("INVITED"))
                .andExpect(jsonPath("$[3].name").value("Ian Invited"))
                .andExpect(jsonPath("$[0].password").doesNotExist())
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist())
                .andExpect(jsonPath("$[0].emailVerified").doesNotExist())
                .andExpect(content().string(not(containsString("fakeHashOnlyForThisTest"))));
        verify(service).list(actor.getId(), orgId);
    }

    @Test
    void aHiddenEmailIsSerializedAsAnExplicitNullAndTheShapeStaysTheSame() throws Exception {
        when(service.list(actor.getId(), orgId)).thenReturn(List.of(
                new OrganizationMembershipView(UUID.randomUUID(), UUID.randomUUID(), orgId, "Olivia Owner", null,
                        OrganizationRole.ORGANIZATION_OWNER, MembershipStatus.ACTIVE, T0, T0)));

        mockMvc.perform(get("/api/organizations/" + orgId + "/memberships").header("Authorization", "Bearer good-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]", aMapWithSize(9)))
                .andExpect(jsonPath("$[0].name").value("Olivia Owner"))
                .andExpect(jsonPath("$[0].email").value(nullValue()))
                .andExpect(content().string(not(containsString("owner@example.com"))));
    }

    @Test
    void anotherOrganizationsMembersAreNotFoundForANonMember() throws Exception {
        UUID other = UUID.randomUUID();
        when(service.list(actor.getId(), other)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));

        mockMvc.perform(get("/api/organizations/" + other + "/memberships").header("Authorization", "Bearer good-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Organization not found"));
    }

    @Test
    void theListRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/organizations/" + orgId + "/memberships")).andExpect(status().isUnauthorized());
    }
}
