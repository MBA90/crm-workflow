package com.crm.workflow.event;

import com.crm.workflow.domain.WorkflowRequest;
import com.crm.workflow.domain.WorkflowRequestStep;
import com.crm.workflow.domain.enums.OverallStatus;
import com.crm.workflow.domain.enums.RequestStepStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * A single workflow status transition (request-level or step-level). Published whenever the engine
 * changes state; listeners translate it into side effects such as the approval-history audit trail.
 *
 * <p>Use the named factories rather than the canonical constructor: each one encodes the from/to
 * pair of one real transition, so call sites only supply what actually varies.
 */
public record WorkflowTransitionEvent(
        UUID requestId,
        UUID requestStepId,
        UUID actorId,
        String actorName,
        String fromStatus,
        String toStatus,
        Instant occurredAt) {

    // --- request-level transitions ---

    public static WorkflowTransitionEvent created(WorkflowRequest request) {
        return requestLevel(request, request.getRequestedBy(), request.getRequesterName(),
                null, OverallStatus.DRAFT, request.getCreatedAt());
    }

    public static WorkflowTransitionEvent submitted(WorkflowRequest request) {
        return requestLevel(request, request.getRequestedBy(), request.getRequesterName(),
                OverallStatus.DRAFT, OverallStatus.IN_PROGRESS, Instant.now());
    }

    public static WorkflowTransitionEvent requestApproved(WorkflowRequest request, UUID actorId, String actorName) {
        return requestLevel(request, actorId, actorName, OverallStatus.IN_PROGRESS, OverallStatus.APPROVED, Instant.now());
    }

    public static WorkflowTransitionEvent requestRejected(WorkflowRequest request, UUID actorId, String actorName) {
        return requestLevel(request, actorId, actorName, OverallStatus.IN_PROGRESS, OverallStatus.REJECTED, Instant.now());
    }

    // --- step-level transitions ---

    public static WorkflowTransitionEvent stepApproved(WorkflowRequestStep step, UUID actorId, String actorName) {
        return stepLevel(step, actorId, actorName, RequestStepStatus.ACTIVE, RequestStepStatus.APPROVED, Instant.now());
    }

    public static WorkflowTransitionEvent stepRejected(WorkflowRequestStep step, UUID actorId, String actorName) {
        return stepLevel(step, actorId, actorName, RequestStepStatus.ACTIVE, RequestStepStatus.REJECTED, Instant.now());
    }

    public static WorkflowTransitionEvent stepActivated(WorkflowRequestStep step, UUID actorId, String actorName) {
        return stepLevel(step, actorId, actorName, RequestStepStatus.PENDING, RequestStepStatus.ACTIVE, Instant.now());
    }

    private static WorkflowTransitionEvent requestLevel(WorkflowRequest request, UUID actorId, String actorName,
            OverallStatus from, OverallStatus to, Instant at) {
        return new WorkflowTransitionEvent(request.getRequestId(), null, actorId, actorName,
                from == null ? null : from.name(), to.name(), at);
    }

    private static WorkflowTransitionEvent stepLevel(WorkflowRequestStep step, UUID actorId, String actorName,
            RequestStepStatus from, RequestStepStatus to, Instant at) {
        return new WorkflowTransitionEvent(step.getRequestId(), step.getRequestStepId(), actorId, actorName,
                from.name(), to.name(), at);
    }
}
