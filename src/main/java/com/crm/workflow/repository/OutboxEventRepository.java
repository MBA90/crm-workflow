package com.crm.workflow.repository;

import com.crm.workflow.domain.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    List<OutboxEvent> findByPublishedFalseOrderByCreatedAtAsc();

    /**
     * Only ACCOUNT/CREATE approvals are handled today; other entityType/action combinations
     * are left unpublished for a future handler rather than matched here.
     */
    @Query(value = """
            SELECT * FROM outbox
            WHERE published = false
              AND attempt_count < :maxAttempts
              AND event_type = 'WORKFLOW_APPROVED'
              AND payload ->> 'entityType' = 'ACCOUNT'
              AND payload ->> 'action' = 'CREATE'
            ORDER BY created_at ASC
            LIMIT :batchSize
            """, nativeQuery = true)
    List<OutboxEvent> findAccountCreationCandidates(@Param("maxAttempts") int maxAttempts, @Param("batchSize") int batchSize);
}
