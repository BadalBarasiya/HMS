package com.hotelmanagement.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Reads the V7 migration as text (no database): it must change only the cancelled-by CHECK constraint of
 * organization_invitations, and the earlier migrations must still be present. The behaviour of the new
 * constraint against a real PostgreSQL database is covered by OrganizationInvitationPersistenceTest.
 */
class V7MigrationTest {

    private static final String V7 = "db/migration/V7__allow_system_invitation_cancellation.sql";

    private static String sql() throws IOException {
        try (InputStream stream = V7MigrationTest.class.getClassLoader().getResourceAsStream(V7)) {
            assertNotNull(stream, "V7 migration is missing from the classpath");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The SQL without "--" comment lines, so comments cannot hide or fake a statement. */
    private static String statements() throws IOException {
        StringBuilder code = new StringBuilder();
        for (String line : sql().split("\n")) {
            if (!line.trim().startsWith("--")) {
                code.append(line).append('\n');
            }
        }
        return code.toString();
    }

    @Test
    void replacesOnlyTheCancelledByConstraint() throws IOException {
        String code = statements();

        assertTrue(code.contains("DROP CONSTRAINT organization_invitations_cancelled_by_consistency"));
        assertTrue(code.contains("ADD CONSTRAINT organization_invitations_cancelled_by_only_when_cancelled"));
        assertTrue(code.contains("CHECK (cancelled_by_user_id IS NULL OR status = 'CANCELLED')"));
        assertEquals(2, Pattern.compile("(?i)\\balter\\s+table\\s+organization_invitations\\b").matcher(code).results().count());
        assertEquals(1, Pattern.compile("(?i)\\bdrop\\b").matcher(code).results().count(), "only one DROP");
    }

    @Test
    void touchesNoOtherTableRowOrColumn() throws IOException {
        String code = statements();

        for (String forbidden : List.of("create table", "drop table", "drop column", "add column", "alter column",
                "truncate", "insert into", "delete from", "drop index", "create index", "create unique index")) {
            assertFalse(code.toLowerCase().contains(forbidden), "V7 must not use: " + forbidden);
        }
        assertFalse(Pattern.compile("(?im)^\\s*update\\s+[a-z_]+\\s+set\\b").matcher(code).find());
        for (String other : List.of("users", "organizations", "organization_memberships", "audit_events",
                "email_verification_tokens", "hotels")) {
            assertFalse(Pattern.compile("(?i)\\b" + other + "\\b").matcher(code).find(), "V7 must not mention " + other);
        }
    }

    @Test
    void doesNotDropTheClosedAtRuleForCancelledInvitations() throws IOException {
        assertFalse(statements().contains("organization_invitations_closed_consistency"));
    }

    @Test
    void earlierMigrationsAreStillPresent() {
        for (String earlier : List.of(
                "V1__organizations_and_hotels.sql", "V2__hotel_status_and_update_timestamps.sql",
                "V3__create_users.sql", "V4__organization_memberships.sql", "V5__extend_membership_values.sql",
                "V6__email_verification_invitations_and_audit.sql")) {
            assertNotNull(V7MigrationTest.class.getClassLoader().getResource("db/migration/" + earlier), earlier);
        }
    }
}
