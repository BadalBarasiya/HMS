package com.hotelmanagement.audit;

import java.util.List;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/**
 * Deliberately not a JpaRepository: audit events can only be added and read. There is no delete or
 * bulk-update method to call by mistake, and the database also rejects UPDATE and DELETE.
 */
public interface AuditEventRepository extends Repository<AuditEvent, UUID> {

    AuditEvent save(AuditEvent event);

    /** The history of one record, oldest first. Callers decide who may read it. */
    List<AuditEvent> findBySubjectTypeAndSubjectIdOrderByOccurredAtAsc(
            AuditSubjectType subjectType, UUID subjectId);

    /** An organization's recent history, newest first. Callers decide who may read it. */
    List<AuditEvent> findByOrganizationIdOrderByOccurredAtDesc(UUID organizationId);
}
