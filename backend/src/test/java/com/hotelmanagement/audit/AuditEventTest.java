package com.hotelmanagement.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditEventTest {

    private static final Instant T0 = Instant.parse("2026-12-22T00:00:00Z");
    private final UUID actor = UUID.randomUUID();
    private final UUID organization = UUID.randomUUID();
    private final UUID invitation = UUID.randomUUID();

    private AuditEvent eventWith(Map<String, ?> details) {
        return AuditEvent.of(T0, actor, AuditAction.INVITATION_CREATED, organization,
                AuditSubjectType.INVITATION, invitation, details);
    }

    @Test
    void recordsWhoDidWhatToWhichRecordAndWhen() {
        AuditEvent event = eventWith(Map.of("role", "ORGANIZATION_ADMIN"));

        assertNotNull(event.getId());
        assertEquals(T0, event.getOccurredAt());
        assertEquals(actor, event.getActorUserId());
        assertEquals(AuditAction.INVITATION_CREATED, event.getAction());
        assertEquals(organization, event.getOrganizationId());
        assertEquals(AuditSubjectType.INVITATION, event.getSubjectType());
        assertEquals(invitation, event.getSubjectId());
        assertEquals("ORGANIZATION_ADMIN", event.getDetails().get("role"));
    }

    @Test
    void theSystemCanActWithoutAUserAndDetailsAreOptional() {
        AuditEvent event = AuditEvent.of(T0, null, AuditAction.INVITATION_EXPIRED, null,
                AuditSubjectType.INVITATION, invitation, null);

        assertNull(event.getActorUserId());
        assertNull(event.getOrganizationId());
        assertNull(event.getDetails());
    }

    @Test
    void detailsAreCopiedAndReadOnly() {
        Map<String, Object> original = new LinkedHashMap<>();
        original.put("sendCount", 2);

        AuditEvent event = eventWith(original);
        original.put("sendCount", 99);

        assertEquals(2, event.getDetails().get("sendCount"));
        assertThrows(UnsupportedOperationException.class, () -> event.getDetails().put("x", "y"));
    }

    @Test
    void acceptsTextNumbersBooleansAndNullValues() {
        Map<String, Object> details = new HashMap<>();
        details.put("role", "ORGANIZATION_MEMBER");
        details.put("sendCount", 3);
        details.put("wasExpired", true);
        details.put("note", null);

        assertEquals(4, eventWith(details).getDetails().size());
    }

    @Test
    void refusesDetailKeysThatCouldHoldSecretsOrAddresses() {
        for (String key : List.of("token", "verificationToken", "tokenHash", "hash", "password", "newPassword",
                "secret", "clientSecret", "email", "invitedEmail", "EMAIL", "Token")) {
            assertThrows(IllegalArgumentException.class, () -> eventWith(Map.of(key, "value")), key);
        }
    }

    @Test
    void allowsHarmlessKeys() {
        eventWith(Map.of("role", "ORGANIZATION_ADMIN", "previousExpiresAt", "2026-12-29T00:00:00Z",
                "invitedUserId", UUID.randomUUID().toString()));
    }

    @Test
    void refusesBlankKeysAndComplexValues() {
        assertThrows(IllegalArgumentException.class, () -> eventWith(Map.of(" ", "value")));
        assertThrows(IllegalArgumentException.class, () -> eventWith(Map.of("items", List.of("a"))));
        assertThrows(IllegalArgumentException.class, () -> eventWith(Map.of("nested", Map.of("a", "b"))));
        assertThrows(IllegalArgumentException.class, () -> eventWith(Map.of("object", new Object())));
    }

    @Test
    void requiresTimeActionSubjectTypeAndSubjectId() {
        assertThrows(NullPointerException.class, () -> AuditEvent.of(null, actor, AuditAction.EMAIL_VERIFIED,
                null, AuditSubjectType.USER, actor, null));
        assertThrows(NullPointerException.class, () -> AuditEvent.of(T0, actor, null,
                null, AuditSubjectType.USER, actor, null));
        assertThrows(NullPointerException.class, () -> AuditEvent.of(T0, actor, AuditAction.EMAIL_VERIFIED,
                null, null, actor, null));
        assertThrows(NullPointerException.class, () -> AuditEvent.of(T0, actor, AuditAction.EMAIL_VERIFIED,
                null, AuditSubjectType.USER, null, null));
    }
}
