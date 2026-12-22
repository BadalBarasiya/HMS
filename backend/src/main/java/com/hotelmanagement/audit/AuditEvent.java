package com.hotelmanagement.audit;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One immutable fact about something that happened: who did what to which record, and when.
 *
 * <p>Append-only: there are no setters, the columns are not updatable, and the database rejects UPDATE
 * and DELETE with a trigger. The optional {@code details} map holds a few simple values (text, numbers,
 * booleans). It must never carry tokens, passwords, secrets or email addresses, and the constructor
 * refuses keys that look like they would.
 */
@Entity
@Table(name = "audit_events")
public class AuditEvent {

    private static final Set<String> FORBIDDEN_KEY_PARTS = Set.of("token", "password", "secret", "email", "hash");

    @Id
    private UUID id;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    /** The user who acted; null for something the system itself did. */
    @Column(name = "actor_user_id", updatable = false)
    private UUID actorUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 48)
    private AuditAction action;

    @Column(name = "organization_id", updatable = false)
    private UUID organizationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "subject_type", nullable = false, updatable = false, length = 32)
    private AuditSubjectType subjectType;

    @Column(name = "subject_id", nullable = false, updatable = false)
    private UUID subjectId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "details", updatable = false)
    private Map<String, Object> details;

    protected AuditEvent() {}

    private AuditEvent(
            Instant occurredAt, UUID actorUserId, AuditAction action, UUID organizationId,
            AuditSubjectType subjectType, UUID subjectId, Map<String, Object> details) {
        this.id = UUID.randomUUID();
        this.occurredAt = occurredAt;
        this.actorUserId = actorUserId;
        this.action = action;
        this.organizationId = organizationId;
        this.subjectType = subjectType;
        this.subjectId = subjectId;
        this.details = details;
    }

    /**
     * Creates an audit event.
     *
     * @param actorUserId    the acting user, or null when the system acted
     * @param organizationId the organization concerned, or null
     * @param details        small map of simple values, or null; refused if a key or value is unsafe
     */
    public static AuditEvent of(
            Instant occurredAt, UUID actorUserId, AuditAction action, UUID organizationId,
            AuditSubjectType subjectType, UUID subjectId, Map<String, ?> details) {
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(subjectType, "subjectType");
        Objects.requireNonNull(subjectId, "subjectId");
        return new AuditEvent(occurredAt, actorUserId, action, organizationId, subjectType, subjectId,
                copyAndCheck(details));
    }

    private static Map<String, Object> copyAndCheck(Map<String, ?> details) {
        if (details == null) {
            return null;
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : details.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("Audit detail keys must not be blank");
            }
            String lower = key.toLowerCase(Locale.ROOT);
            for (String forbidden : FORBIDDEN_KEY_PARTS) {
                if (lower.contains(forbidden)) {
                    throw new IllegalArgumentException("Audit details must not contain '" + forbidden + "' data");
                }
            }
            Object value = entry.getValue();
            if (value != null && !(value instanceof String) && !(value instanceof Number)
                    && !(value instanceof Boolean)) {
                throw new IllegalArgumentException("Audit detail values must be text, numbers or booleans");
            }
            copy.put(key, value);
        }
        return copy;
    }

    public UUID getId() { return id; }
    public Instant getOccurredAt() { return occurredAt; }
    public UUID getActorUserId() { return actorUserId; }
    public AuditAction getAction() { return action; }
    public UUID getOrganizationId() { return organizationId; }
    public AuditSubjectType getSubjectType() { return subjectType; }
    public UUID getSubjectId() { return subjectId; }
    /** A read-only view of the details, or null. */
    public Map<String, Object> getDetails() {
        return details == null ? null : Collections.unmodifiableMap(details);
    }
}
