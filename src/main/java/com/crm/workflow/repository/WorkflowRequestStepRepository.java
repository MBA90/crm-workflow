package com.crm.workflow.repository;

import com.crm.workflow.domain.WorkflowRequestStep;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkflowRequestStepRepository extends JpaRepository<WorkflowRequestStep, UUID> {

    /**
     * Resolves the owning request id for a step without loading the step entity, so the caller can
     * lock the request aggregate <em>before</em> reading the step's mutable state.
     */
    @Query("SELECT s.requestId FROM WorkflowRequestStep s WHERE s.requestStepId = :requestStepId")
    Optional<UUID> findRequestIdByStepId(@Param("requestStepId") UUID requestStepId);

    List<WorkflowRequestStep> findByRequestIdOrderByStepOrderAsc(UUID requestId);

    List<WorkflowRequestStep> findByRequestIdAndStepOrder(UUID requestId, Integer stepOrder);

    List<WorkflowRequestStep> findByRequestIdInOrderByStepOrderAsc(Collection<UUID> requestIds);
}
