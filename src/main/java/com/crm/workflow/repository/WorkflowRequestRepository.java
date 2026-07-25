package com.crm.workflow.repository;

import com.crm.workflow.domain.WorkflowRequest;
import com.crm.workflow.domain.enums.OverallStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkflowRequestRepository extends JpaRepository<WorkflowRequest, UUID> {

    List<WorkflowRequest> findByOverallStatusIn(Collection<OverallStatus> overallStatuses);

    boolean existsByEntityTypeAndEntityIdAndOverallStatusIn(
            String entityType, UUID entityId, Collection<OverallStatus> overallStatuses);

    /**
     * Loads the request for update ({@code SELECT ... FOR UPDATE}), taking a row-level write lock
     * held until the surrounding transaction commits. Used to serialize concurrent state changes on
     * a single request (decisions, submission) so quorum counting and step advancement are race-free.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM WorkflowRequest r WHERE r.requestId = :requestId")
    Optional<WorkflowRequest> findByIdForUpdate(@Param("requestId") UUID requestId);
}
