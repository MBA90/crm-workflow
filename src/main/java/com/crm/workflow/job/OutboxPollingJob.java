package com.crm.workflow.job;

import com.crm.workflow.domain.OutboxEvent;
import com.crm.workflow.repository.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Polls the outbox for approved ACCOUNT/CREATE workflow requests and pushes them to crm-account.
 * ShedLock keeps this to a single active runner across all cloud instances; fixedDelayString (as
 * opposed to fixedRate) additionally stops a slow run from overlapping itself on the same instance.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxPollingJob {

    private final OutboxEventRepository outboxEventRepository;
    private final OutboxAccountCreationProcessor processor;

    @Value("${job.outbox.max-attempts}")
    private int maxAttempts;

    @Value("${job.outbox.batch-size}")
    private int batchSize;

    @Scheduled(fixedDelayString = "${job.outbox.poll-interval-ms}")
    @SchedulerLock(name = "outboxAccountCreationPoller", lockAtMostFor = "PT5M", lockAtLeastFor = "PT10S")
    public void pollAndPushAccountCreations() {
        List<OutboxEvent> candidates = outboxEventRepository.findAccountCreationCandidates(maxAttempts, batchSize);
        if (candidates.isEmpty()) {
            return;
        }

        log.info("Processing {} outbox event(s) for account creation", candidates.size());
        for (OutboxEvent candidate : candidates) {
            try {
                processor.process(candidate.getEventId());
            } catch (Exception ex) {
                log.error("Unexpected error processing outbox event {}", candidate.getEventId(), ex);
            }
        }
    }
}
