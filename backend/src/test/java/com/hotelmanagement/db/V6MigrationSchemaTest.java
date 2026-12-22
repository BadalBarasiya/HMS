package com.hotelmanagement.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hotelmanagement.audit.AuditEvent;
import com.hotelmanagement.auth.verification.EmailVerificationToken;
import com.hotelmanagement.invitation.OrganizationInvitation;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Reads the V6 migration as text (no database) and checks it against the new entities. This catches a
 * typo, a missing column or a nullability mismatch before Hibernate's schema validation or Flyway would,
 * and checks that V6 is purely additive. It is a safety net, not a replacement for running the
 * PostgreSQL integration tests, which apply V6 to the test database.
 */
class V6MigrationSchemaTest {

    private static final String V6 = "db/migration/V6__email_verification_invitations_and_audit.sql";

    private static final Pattern COLUMN_LINE = Pattern.compile(
            "^\\s+([a-z_]+)\\s+(uuid|varchar\\((\\d+)\\)|timestamptz|integer|jsonb)(?=[\\s,])(.*)$");

    private static String sql() throws IOException {
        try (InputStream stream = V6MigrationSchemaTest.class.getClassLoader().getResourceAsStream(V6)) {
            assertNotNull(stream, "V6 migration is missing from the classpath");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The text of one CREATE TABLE statement, from its first line to the closing ");". */
    private static String tableBlock(String sql, String table) {
        Matcher start = Pattern.compile("(?m)^CREATE TABLE " + table + " \\(\\s*$").matcher(sql);
        assertTrue(start.find(), "V6 does not create table " + table);
        int end = sql.indexOf("\n);", start.end());
        assertTrue(end > 0, "Could not find the end of table " + table);
        return sql.substring(start.end(), end);
    }

    private record SqlColumn(String type, Integer length, boolean notNull) {}

    private static Map<String, SqlColumn> sqlColumns(String block) {
        Map<String, SqlColumn> columns = new LinkedHashMap<>();
        for (String line : block.split("\n")) {
            Matcher matcher = COLUMN_LINE.matcher(line);
            if (matcher.matches() && !line.trim().startsWith("CONSTRAINT")) {
                String rest = matcher.group(4);
                boolean notNull = rest.contains("NOT NULL") || rest.contains("PRIMARY KEY");
                Integer length = matcher.group(3) == null ? null : Integer.valueOf(matcher.group(3));
                columns.put(matcher.group(1), new SqlColumn(matcher.group(2), length, notNull));
            }
        }
        return columns;
    }

    private static Map<String, SqlColumn> entityColumns(Class<?> entity) {
        Map<String, SqlColumn> columns = new LinkedHashMap<>();
        for (Field field : entity.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            Column column = field.getAnnotation(Column.class);
            JoinColumn join = field.getAnnotation(JoinColumn.class);
            boolean id = field.isAnnotationPresent(Id.class);
            String name;
            boolean notNull;
            Integer length = null;
            if (id) {
                name = "id";
                notNull = true;
            } else if (join != null) {
                name = join.name();
                notNull = !join.nullable();
            } else if (column != null) {
                name = column.name();
                notNull = !column.nullable();
                length = column.length();
            } else {
                throw new AssertionError(entity.getSimpleName() + "." + field.getName()
                        + " has no @Id, @Column or @JoinColumn");
            }
            assertFalse(name.isBlank(), entity.getSimpleName() + "." + field.getName() + " needs an explicit column name");
            columns.put(name, new SqlColumn(null, length, notNull));
        }
        return columns;
    }

    private void assertEntityMatchesTable(Class<?> entity) throws IOException {
        String table = entity.getAnnotation(Table.class).name();
        Map<String, SqlColumn> inSql = sqlColumns(tableBlock(sql(), table));
        Map<String, SqlColumn> inEntity = entityColumns(entity);

        assertEquals(new LinkedHashSet<>(inSql.keySet()), new LinkedHashSet<>(inEntity.keySet()),
                "columns of " + table + " differ between V6 and " + entity.getSimpleName());

        for (Map.Entry<String, SqlColumn> entry : inEntity.entrySet()) {
            SqlColumn sqlColumn = inSql.get(entry.getKey());
            assertEquals(sqlColumn.notNull(), entry.getValue().notNull(),
                    table + "." + entry.getKey() + ": NOT NULL differs between V6 and the entity");
            if (sqlColumn.length() != null && entry.getValue().length() != null) {
                assertEquals(sqlColumn.length(), entry.getValue().length(),
                        table + "." + entry.getKey() + ": varchar length differs between V6 and the entity");
            }
        }
    }

    @Test
    void emailVerificationTokenEntityMatchesTheMigration() throws IOException {
        assertEntityMatchesTable(EmailVerificationToken.class);
    }

    @Test
    void organizationInvitationEntityMatchesTheMigration() throws IOException {
        assertEntityMatchesTable(OrganizationInvitation.class);
    }

    @Test
    void auditEventEntityMatchesTheMigration() throws IOException {
        assertEntityMatchesTable(AuditEvent.class);
    }

    @Test
    void createsExactlyTheThreeNewTables() throws IOException {
        Matcher matcher = Pattern.compile("(?m)^CREATE TABLE ([a-z_]+) \\(").matcher(sql());
        Set<String> created = new LinkedHashSet<>();
        while (matcher.find()) {
            created.add(matcher.group(1));
        }

        assertEquals(Set.of("email_verification_tokens", "organization_invitations", "audit_events"), created);
    }

    @Test
    void isPurelyAdditive() throws IOException {
        String sql = sql();

        assertFalse(Pattern.compile("(?im)^\\s*alter\\s+table\\b").matcher(sql).find(), "V6 must not alter tables");
        assertFalse(Pattern.compile("(?im)^\\s*drop\\b").matcher(sql).find(), "V6 must not drop anything");
        assertFalse(Pattern.compile("(?im)^\\s*truncate\\b").matcher(sql).find(), "V6 must not truncate");
        assertFalse(Pattern.compile("(?im)^\\s*insert\\s+into\\b").matcher(sql).find(), "V6 must not insert rows");
        assertFalse(Pattern.compile("(?im)^\\s*update\\s+[a-z_]+\\s+set\\b").matcher(sql).find(), "V6 must not update rows");
        assertFalse(Pattern.compile("(?im)^\\s*delete\\s+from\\b").matcher(sql).find(), "V6 must not delete rows");
    }

    @Test
    void existingTablesAreOnlyReferencedNeverRedefined() throws IOException {
        String sql = sql();

        for (String existing : List.of("users", "organizations", "organization_memberships", "hotels")) {
            assertFalse(Pattern.compile("(?im)^create\\s+table\\s+" + existing + "\\b").matcher(sql).find(),
                    "V6 must not create " + existing);
        }
    }

    @Test
    void abortsInsteadOfLeavingAmbiguousInvitedMemberships() throws IOException {
        String sql = sql();

        assertTrue(sql.contains("WHERE status = 'INVITED'"));
        assertTrue(sql.contains("RAISE EXCEPTION 'V6 aborted"));
    }

    @Test
    void keepsTheDatabaseBackstopsTheDesignRelies() throws IOException {
        String sql = sql();

        assertTrue(sql.contains("CREATE UNIQUE INDEX organization_invitations_one_pending_idx"));
        assertTrue(sql.contains("WHERE status = 'PENDING'"));
        assertTrue(sql.contains("CHECK (status <> 'ACCEPTED' OR closed_at < expires_at)"));
        assertTrue(sql.contains("CREATE TRIGGER audit_events_append_only"));
        assertTrue(sql.contains("BEFORE UPDATE OR DELETE ON audit_events"));
        assertTrue(sql.contains("CONSTRAINT email_verification_tokens_hash_unique UNIQUE (token_hash)"));
    }

    @Test
    void earlierMigrationsAreStillPresent() {
        for (String earlier : List.of(
                "V1__organizations_and_hotels.sql", "V2__hotel_status_and_update_timestamps.sql",
                "V3__create_users.sql", "V4__organization_memberships.sql", "V5__extend_membership_values.sql")) {
            assertNotNull(V6MigrationSchemaTest.class.getClassLoader().getResource("db/migration/" + earlier), earlier);
        }
    }
}
