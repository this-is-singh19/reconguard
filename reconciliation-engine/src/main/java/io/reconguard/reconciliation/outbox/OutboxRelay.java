package io.reconguard.reconciliation.outbox;

import com.fasterxml.jackson.core.type.TypeReference;
import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.reconciliation.consumer.FailurePublisher;
import io.reconguard.reconciliation.domain.OutboxEvent;
import io.reconguard.reconciliation.repository.OutboxEventRepository;
import io.reconguard.reconciliation.tenant.SystemScope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * G2.1: polling relay. Locks a batch of unpublished rows (SKIP LOCKED), publishes each to Kafka and waits for the
 * broker ack, then stamps {@code published_at}. A crash between ack and commit re-sends the row: delivery is
 * at-least-once, consumers dedupe. On the first failure the batch stops, so rows with the same key stay in order.
 */
@Slf4j
@Component
public class OutboxRelay {

    private static final TypeReference<Map<String, String>> HEADERS = new TypeReference<>() {
    };

    private final OutboxEventRepository repository;
    private final FailurePublisher publisher;
    private final TransactionTemplate tx;
    private final int batchSize;
    private final Duration retention;

    public OutboxRelay(OutboxEventRepository repository,
                       FailurePublisher publisher,
                       PlatformTransactionManager transactionManager,
                       @Value("${reconguard.outbox.batch-size:100}") int batchSize,
                       @Value("${reconguard.outbox.retention:PT168H}") Duration retention) {
        this.repository = repository;
        this.publisher = publisher;
        this.tx = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
        this.retention = retention;
    }

    @Scheduled(fixedDelayString = "${reconguard.outbox.interval-ms:1000}")
    public void relay() {
        try {
            SystemScope.run(() -> tx.executeWithoutResult(status -> relayBatch()));
        } catch (RuntimeException e) {
            log.error("Outbox relay run failed; rows stay unpublished and are retried", e);
        }
    }

    /** Returns rows published; package-private for tests. */
    int relayBatch() {
        int published = 0;
        for (OutboxEvent row : repository.lockUnpublished(PageRequest.ofSize(batchSize))) {
            try {
                TransactionFailureEvent payload = OutboxService.JSON.readValue(row.getPayload(), TransactionFailureEvent.class);
                Map<String, String> headers = row.getHeaders() == null ? Map.of()
                        : OutboxService.JSON.readValue(row.getHeaders(), HEADERS);
                publisher.sendBlocking(row.getTopic(), row.getMsgKey(), payload, headers, row.getTenantId(), 10, TimeUnit.SECONDS);
                row.setPublishedAt(Instant.now());
                row.setLastError(null);
                published++;
            } catch (Exception e) {
                row.setAttempts(row.getAttempts() + 1);
                row.setLastError(truncate(e.toString()));
                log.warn("Outbox publish failed for {} (attempt {}); stopping batch to keep key order",
                        row.getId(), row.getAttempts(), e);
                repository.save(row);
                break;
            }
            repository.save(row);
        }
        return published;
    }

    @Scheduled(fixedDelayString = "${reconguard.outbox.purge-interval-ms:3600000}",
            initialDelayString = "${reconguard.outbox.purge-interval-ms:3600000}")
    public void purgePublished() {
        try {
            SystemScope.run(() -> tx.executeWithoutResult(status -> {
                int removed = repository.deletePublishedBefore(Instant.now().minus(retention));
                if (removed > 0) {
                    log.info("Purged {} published outbox rows older than {}", removed, retention);
                }
            }));
        } catch (RuntimeException e) {
            log.error("Outbox purge failed", e);
        }
    }

    private static String truncate(String s) {
        return s.length() > 1000 ? s.substring(0, 1000) : s;
    }
}
