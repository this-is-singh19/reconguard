package io.reconguard.ai.resilience;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.ai.consumer.TransactionFailureConsumer;
import io.reconguard.ai.repository.ReclassificationQueueRepository;
import io.reconguard.common.event.TransactionFailureEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * G3.3: re-classifies failures that were parked while embeddings were unavailable. Skips the whole cycle while the
 * circuit is open so a down provider is not hammered. Rows that keep failing are marked EXHAUSTED after
 * {@code reconguard.ai.reclassification.max-attempts}.
 */
@Slf4j
@Component
public class ReclassificationJob {

    @Configuration
    @EnableScheduling
    static class SchedulingConfig {
    }

    private final ReclassificationQueueRepository queue;
    private final TransactionFailureConsumer consumer;
    private final ResilientEmbedder embedder;
    private final ObjectMapper objectMapper;
    private final int batchSize;
    private final int maxAttempts;

    public ReclassificationJob(ReclassificationQueueRepository queue, TransactionFailureConsumer consumer,
                               ResilientEmbedder embedder, ObjectMapper objectMapper,
                               @Value("${reconguard.ai.reclassification.batch-size:20}") int batchSize,
                               @Value("${reconguard.ai.reclassification.max-attempts:10}") int maxAttempts) {
        this.queue = queue;
        this.consumer = consumer;
        this.embedder = embedder;
        this.objectMapper = objectMapper;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
    }

    @Scheduled(fixedDelayString = "${reconguard.ai.reclassification.interval-ms:30000}")
    public void run() {
        if (embedder.isOpen()) {
            log.debug("Embedding circuit open; skipping re-classification cycle");
            return;
        }
        for (var row : queue.due(batchSize)) {
            try {
                TransactionFailureEvent event = objectMapper.readValue(row.payload(), TransactionFailureEvent.class);
                if (consumer.reclassify(event)) {
                    queue.markDone(row.tenantId(), row.transactionId());
                } else if (row.attempts() + 1 >= maxAttempts) {
                    queue.markExhausted(row.id());
                    log.error("Re-classification exhausted for tenant={} tx={}", row.tenantId(), row.transactionId());
                }
            } catch (Exception e) {
                log.warn("Re-classification failed for tenant={} tx={}: {}", row.tenantId(), row.transactionId(),
                        e.toString());
            }
        }
    }
}
