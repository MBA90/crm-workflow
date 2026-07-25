package com.crm.workflow.event;

import com.crm.workflow.domain.ApprovalHistory;
import com.crm.workflow.service.ApprovalHistoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Records every {@link WorkflowTransitionEvent} into the approval-history audit trail. Runs
 * synchronously in the publisher's thread and transaction, so the row is committed atomically with
 * the transition that produced it.
 */
@Component
@RequiredArgsConstructor
public class ApprovalHistoryListener {

    private final ApprovalHistoryService historyService;

    @EventListener
    public void on(WorkflowTransitionEvent event) {
        ApprovalHistory history = new ApprovalHistory();
        history.setRequestId(event.requestId());
        history.setRequestStepId(event.requestStepId());
        history.setActorId(event.actorId());
        history.setActorName(event.actorName());
        history.setFromStatus(event.fromStatus());
        history.setToStatus(event.toStatus());
        history.setOccurredAt(event.occurredAt());
        historyService.save(history);
    }
}
