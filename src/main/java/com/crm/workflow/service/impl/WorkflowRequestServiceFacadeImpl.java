package com.crm.workflow.service.impl;

import com.crm.workflow.config.SecurityUtil;
import com.crm.workflow.config.UserPrincipal;
import com.crm.workflow.domain.OutboxEvent;
import com.crm.workflow.domain.WorkflowDefinition;
import com.crm.workflow.domain.WorkflowDefinitionStep;
import com.crm.workflow.domain.WorkflowRequest;
import com.crm.workflow.domain.WorkflowRequestStep;
import com.crm.workflow.domain.WorkflowStepDecision;
import com.crm.workflow.domain.enums.ApprovalType;
import com.crm.workflow.domain.enums.DecisionOutcome;
import com.crm.workflow.domain.enums.OutboxEventType;
import com.crm.workflow.domain.enums.OverallStatus;
import com.crm.workflow.domain.enums.RequestStepStatus;
import com.crm.workflow.dto.request.WorkflowRequestCreateRequest;
import com.crm.workflow.dto.request.WorkflowRequestStepDecisionRequest;
import com.crm.workflow.dto.WorkflowRequestDto;
import com.crm.workflow.event.WorkflowTransitionEvent;
import com.crm.workflow.exception.InvalidWorkflowRequestException;
import com.crm.workflow.exception.WorkflowDefinitionNotFoundException;
import com.crm.workflow.exception.WorkflowRequestNotFoundException;
import com.crm.workflow.exception.WorkflowRequestStepNotFoundException;
import com.crm.workflow.mapper.WorkflowRequestMapper;
import com.crm.workflow.mapper.WorkflowRequestStepMapper;
import com.crm.workflow.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class WorkflowRequestServiceFacadeImpl implements WorkflowRequestServiceFacade {

    private static final List<OverallStatus> IN_FLIGHT_STATUSES = List.of(OverallStatus.IN_PROGRESS);

    private final WorkflowRequestService requestService;
    private final WorkflowRequestStepService requestStepService;
    private final WorkflowDefinitionService definitionService;
    private final WorkflowDefinitionStepService definitionStepService;
    private final WorkflowStepDecisionService stepDecisionService;
    private final OutboxEventService outboxService;
    private final WorkflowRequestMapper requestMapper;
    private final WorkflowRequestStepMapper requestStepMapper;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher events;

    @Override
    public WorkflowRequestDto create(WorkflowRequestCreateRequest createRequest) {
        WorkflowDefinition definition = definitionService
                .findByEntityTypeAndActionAndActiveTrue(createRequest.entityType(), createRequest.action())
                .orElseThrow(() -> new WorkflowDefinitionNotFoundException(createRequest.entityType(), createRequest.action()));

        UserPrincipal principal = SecurityUtil.getUserPrincipal();

        WorkflowRequest request = new WorkflowRequest();
        request.setDefinitionId(definition.getDefinitionId());
        request.setEntityType(createRequest.entityType().name());
        request.setEntityId(createRequest.entityId());
        request.setAction(createRequest.action());
        request.setPayload(createRequest.payload());
        request.setOverallStatus(OverallStatus.DRAFT);
        request.setRequestedBy(principal.userId());
        request.setRequesterName(principal.name());

        request = requestService.save(request);
        events.publishEvent(WorkflowTransitionEvent.created(request));

        return requestMapper.toDto(request, List.of());
    }

    @Override
    public WorkflowRequestDto submit(UUID requestId) {
        // Lock the request so a draft can't be submitted twice concurrently (double step snapshot).
        WorkflowRequest workflowRequest = requestService.findByIdForUpdate(requestId)
                .orElseThrow(() -> new WorkflowRequestNotFoundException(requestId));

        if (workflowRequest.getOverallStatus() != OverallStatus.DRAFT) {
            throw new InvalidWorkflowRequestException("Only draft requests can be submitted: " + requestId);
        }

        if (workflowRequest.getEntityId() != null
                && requestService.existsByEntityTypeAndEntityIdAndOverallStatusIn(
                workflowRequest.getEntityType(), workflowRequest.getEntityId(), IN_FLIGHT_STATUSES)) {
            throw new InvalidWorkflowRequestException(
                    "A request is already in progress for " + workflowRequest.getEntityType() + "/" + workflowRequest.getEntityId());
        }

        WorkflowDefinition definition = definitionService.findById(workflowRequest.getDefinitionId())
                .orElseThrow(() -> new WorkflowDefinitionNotFoundException(workflowRequest.getDefinitionId()));

        List<WorkflowDefinitionStep> definitionSteps = definitionStepService
                .findByDefinitionIdOrderByStepOrderAsc(definition.getDefinitionId());
        if (definitionSteps.isEmpty()) {
            throw new InvalidWorkflowRequestException("Definition has no steps: " + definition.getDefinitionId());
        }

        Instant now = Instant.now();
        int firstStepOrder = definitionSteps.get(0).getStepOrder();

        List<WorkflowRequestStep> steps = new ArrayList<>();
        for (WorkflowDefinitionStep definitionStep : definitionSteps) {
            WorkflowRequestStep step = requestStepMapper.toEntity(definitionStep);
            step.setRequestId(workflowRequest.getRequestId());
            step.setSlaDueAt(now.plus(Duration.ofHours(definitionStep.getSlaHours())));
            step.setStatus(definitionStep.getStepOrder() == firstStepOrder
                    ? RequestStepStatus.ACTIVE
                    : RequestStepStatus.PENDING);
            steps.add(step);
        }
        requestStepService.saveAll(steps);

        workflowRequest.setOverallStatus(OverallStatus.IN_PROGRESS);
        workflowRequest.setCurrentStep(firstStepOrder);

        events.publishEvent(WorkflowTransitionEvent.submitted(workflowRequest));

        return requestMapper.toDto(workflowRequest, steps);
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowRequestDto getById(UUID requestId) {
        WorkflowRequest request = findOrThrow(requestId);
        List<WorkflowRequestStep> steps = requestStepService.findByRequestIdOrderByStepOrderAsc(requestId);
        return requestMapper.toDto(request, steps);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowRequestDto> list(Collection<OverallStatus> overallStatuses) {
        List<WorkflowRequest> requests = requestService.findByOverallStatusIn(overallStatuses);
        List<UUID> requestIds = requests.stream().map(WorkflowRequest::getRequestId).toList();
        Map<UUID, List<WorkflowRequestStep>> stepsByRequestId = requestStepService
                .findByRequestIdInOrderByStepOrderAsc(requestIds).stream()
                .collect(Collectors.groupingBy(WorkflowRequestStep::getRequestId));

        return requests.stream()
                .map(request -> requestMapper.toDto(request, stepsByRequestId.getOrDefault(request.getRequestId(), List.of())))
                .toList();
    }

    @Override
    public WorkflowRequestDto decide(UUID requestStepId, WorkflowRequestStepDecisionRequest decision) {
        UUID requestId = requestStepService.findRequestIdByStepId(requestStepId)
                .orElseThrow(() -> new WorkflowRequestStepNotFoundException(requestStepId));

        WorkflowRequest request = requestService.findByIdForUpdate(requestId)
                .orElseThrow(() -> new WorkflowRequestNotFoundException(requestId));

        WorkflowRequestStep step = requestStepService.findById(requestStepId)
                .orElseThrow(() -> new WorkflowRequestStepNotFoundException(requestStepId));

        if (step.getStatus() != RequestStepStatus.ACTIVE) {
            throw new InvalidWorkflowRequestException("Step is not active: " + requestStepId);
        }

        UserPrincipal principal = SecurityUtil.getUserPrincipal();

        if (stepDecisionService.existsByRequestStepIdAndDecidedBy(requestStepId, principal.userId())) {
            throw new InvalidWorkflowRequestException(
                    "Approver has already decided on this step: " + requestStepId);
        }

        Instant now = Instant.now();

        WorkflowStepDecision vote = new WorkflowStepDecision();
        vote.setRequestStepId(requestStepId);
        vote.setDecidedBy(principal.userId());
        vote.setDeciderName(principal.name());
        vote.setDecision(decision.approved() ? DecisionOutcome.APPROVED : DecisionOutcome.REJECTED);
        vote.setComment(decision.comment());
        vote.setDecidedAt(now);
        stepDecisionService.save(vote);

        step.setDecidedBy(principal.userId());
        step.setDeciderName(principal.name());
        step.setComment(decision.comment());
        step.setDecidedAt(now);

        if (!decision.approved()) {
            step.setStatus(RequestStepStatus.REJECTED);
            request.setOverallStatus(OverallStatus.REJECTED);
            request.setCompletedAt(now);

            events.publishEvent(WorkflowTransitionEvent.stepRejected(step, principal.userId(), principal.name()));
            events.publishEvent(WorkflowTransitionEvent.requestRejected(request, principal.userId(), principal.name()));
            publishOutboxEvent(request, OutboxEventType.WORKFLOW_REJECTED, now);

            return requestMapper.toDto(request, requestStepService.findByRequestIdOrderByStepOrderAsc(request.getRequestId()));
        }

        if (step.getApprovalType() == ApprovalType.QUORUM) {
            long approvedVotes = stepDecisionService.countByRequestStepIdAndDecision(requestStepId, DecisionOutcome.APPROVED);
            Integer quorumCount = step.getQuorumCount();
            if (quorumCount == null || approvedVotes < quorumCount) {
                return requestMapper.toDto(request, requestStepService.findByRequestIdOrderByStepOrderAsc(request.getRequestId()));
            }
        }

        step.setStatus(RequestStepStatus.APPROVED);
        events.publishEvent(WorkflowTransitionEvent.stepApproved(step, principal.userId(), principal.name()));

        List<WorkflowRequestStep> siblings = requestStepService
                .findByRequestIdAndStepOrder(request.getRequestId(), step.getStepOrder());

        if (!isGroupSatisfied(step.getApprovalType(), siblings)) {
            return requestMapper.toDto(request, requestStepService.findByRequestIdOrderByStepOrderAsc(request.getRequestId()));
        }

        List<WorkflowRequestStep> allSteps = requestStepService.findByRequestIdOrderByStepOrderAsc(request.getRequestId());

        Integer nextStepOrder = allSteps.stream()
                .map(WorkflowRequestStep::getStepOrder)
                .filter(order -> order > step.getStepOrder())
                .min(Integer::compareTo)
                .orElse(null);

        if (nextStepOrder == null) {
            request.setOverallStatus(OverallStatus.APPROVED);
            request.setCompletedAt(now);
            events.publishEvent(WorkflowTransitionEvent.requestApproved(request, principal.userId(), principal.name()));
            publishOutboxEvent(request, OutboxEventType.WORKFLOW_APPROVED, now);
        } else {
            request.setCurrentStep(nextStepOrder);
            allSteps.stream()
                    .filter(s -> s.getStepOrder().equals(nextStepOrder))
                    .forEach(s -> {
                        s.setStatus(RequestStepStatus.ACTIVE);
                        events.publishEvent(WorkflowTransitionEvent.stepActivated(s, principal.userId(), principal.name()));
                    });
        }

        return requestMapper.toDto(request, allSteps);
    }

    private void publishOutboxEvent(WorkflowRequest request, OutboxEventType eventType, Instant occurredAt) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("requestId", request.getRequestId().toString());
        payload.put("entityType", request.getEntityType());
        if (request.getEntityId() != null) {
            payload.put("entityId", request.getEntityId().toString());
        }
        payload.put("action", request.getAction().name());
        payload.put("occurredAt", occurredAt.toString());
        payload.set("entityPayload", request.getPayload());

        OutboxEvent event = new OutboxEvent();
        event.setAggregateId(request.getRequestId());
        event.setEventType(eventType);
        event.setPayload(payload);
        outboxService.save(event);
    }

    private boolean isGroupSatisfied(ApprovalType approvalType, List<WorkflowRequestStep> siblings) {
        return switch (approvalType) {
            // quorum is verified against workflow_step_decisions before the step is marked APPROVED
            case SINGLE, QUORUM -> true;
            case ALL -> siblings.stream().allMatch(s -> s.getStatus() == RequestStepStatus.APPROVED);
        };
    }

    private WorkflowRequest findOrThrow(UUID requestId) {
        return requestService.findById(requestId)
                .orElseThrow(() -> new WorkflowRequestNotFoundException(requestId));
    }
}
