package com.crm.workflow.job;

import com.crm.workflow.client.AccountFeignClient;
import com.crm.workflow.domain.OutboxEvent;
import com.crm.workflow.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Processes a single outbox row for the ACCOUNT/CREATE case. Runs in its own REQUIRES_NEW
 * transaction per event (called from a plain, non-transactional loop in OutboxPollingJob) so
 * one failing row doesn't roll back progress already made on the others in the same batch.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxAccountCreationProcessor {

    private static final int MAX_ERROR_LENGTH = 2000;

    private final OutboxEventRepository outboxEventRepository;
    private final AccountFeignClient accountFeignClient;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void process(UUID eventId) {
        OutboxEvent event = outboxEventRepository.findById(eventId).orElse(null);
        if (event == null || event.isPublished()) {
            return;
        }

        JsonNode entityPayload = event.getPayload().path("entityPayload");

        try {
            accountFeignClient.createAccount(entityPayload);
            accountFeignClient.markProcessed(Map.of("eventId", eventId.toString()));

            markPublished(event);
        } catch (Exception ex) {
            recordFailure(event, ex.getMessage());
        }

        outboxEventRepository.save(event);
    }

    private void markPublished(OutboxEvent event) {
        event.setPublished(true);
        event.setPublishedAt(Instant.now());
        event.setLastError(null);
    }

    private void recordFailure(OutboxEvent event, String message) {
        event.setAttemptCount(event.getAttemptCount() + 1);
        event.setLastAttemptAt(Instant.now());
        event.setLastError(message == null ? null : message.substring(0, Math.min(message.length(), MAX_ERROR_LENGTH)));
        log.warn("Outbox event {} failed (attempt {}): {}", event.getEventId(), event.getAttemptCount(), message);
    }
}
