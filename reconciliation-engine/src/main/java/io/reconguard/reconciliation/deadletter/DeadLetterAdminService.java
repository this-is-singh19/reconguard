package io.reconguard.reconciliation.deadletter;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.common.logging.TransactionMdc;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.reconciliation.domain.DeadLetterEvent;
import io.reconguard.reconciliation.management.service.ManagementExceptions.ConflictException;
import io.reconguard.reconciliation.management.service.ManagementExceptions.NotFoundException;
import io.reconguard.reconciliation.metrics.ReconMetrics;
import io.reconguard.reconciliation.repository.DeadLetterEventRepository;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * G3.4: operator tooling for the shared DLQ. Every method is scoped to the caller's tenant (tenant comes from the
 * JWT in the controller). Re-drive republishes the stored event to the raw topic with a fresh message id
 * ({@code dlq:<id>}), so the engine inbox (G1.4) does not drop it as a duplicate of the failed delivery. Re-driving
 * twice is refused (status is no longer DEAD).
 */
@Slf4j
@Service
public class DeadLetterAdminService {

    public static final String DEAD = "DEAD";
    public static final String REDRIVEN = "REDRIVEN";
    public static final String DISCARDED = "DISCARDED";

    private final DeadLetterEventRepository repository;
    private final KafkaTemplate<String, Object> kafka;
    private final ObjectMapper objectMapper;
    private final String rawTopic;
    private final AtomicLong depth = new AtomicLong();

    public DeadLetterAdminService(DeadLetterEventRepository repository, KafkaTemplate<String, Object> kafka,
                                  ObjectMapper objectMapper, ReconMetrics metrics,
                                  @Value("${reconguard.topics.raw-transactions}") String rawTopic) {
        this.repository = repository;
        this.kafka = kafka;
        this.objectMapper = objectMapper;
        this.rawTopic = rawTopic;
        metrics.registerDlqDepth(depth::get);
    }

    /** Refreshes the cached depth gauge (a DB count per scrape would be wasteful). */
    @Scheduled(fixedDelayString = "${reconguard.dlq.depth-refresh-ms:15000}", initialDelay = 5000)
    public void refreshDepth() {
        try {
            depth.set(repository.countByStatus(DEAD));
        } catch (RuntimeException e) {
            log.debug("DLQ depth refresh failed: {}", e.toString());
        }
    }

    public Page<DeadLetterEvent> list(String tenantId, String status, int page, int size) {
        return repository.findByTenantIdAndStatusOrderByReceivedAtDesc(
                tenantId, status == null || status.isBlank() ? DEAD : status.toUpperCase(),
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200)));
    }

    public DeadLetterEvent get(String tenantId, long id) {
        return repository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new NotFoundException("Dead letter " + id + " not found"));
    }

    public DeadLetterEvent redrive(String tenantId, long id, String actor) {
        DeadLetterEvent dead = get(tenantId, id);
        requireDead(dead);
        if (dead.getPayload() == null) {
            throw new ConflictException("Dead letter " + id + " has no stored payload (it could not be deserialised); "
                    + "discard it and re-send the source event");
        }
        TransactionEvent event;
        try {
            event = objectMapper.readValue(dead.getPayload(), TransactionEvent.class).withMessageId("dlq:" + id);
        } catch (Exception e) {
            throw new ConflictException("Dead letter " + id + " payload cannot be read: " + e.getMessage());
        }
        try {
            ProducerRecord<String, Object> record = new ProducerRecord<>(rawTopic, null,
                    tenantId + ":" + event.effectiveCorrelationKey(), event);
            record.headers().add(TransactionMdc.TENANT_HEADER, tenantId.getBytes(StandardCharsets.UTF_8));
            record.headers().add(TransactionMdc.CORRELATION_HEADER, ("dlq-redrive-" + id).getBytes(StandardCharsets.UTF_8));
            kafka.send(record).get(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Re-drive of dead letter " + id + " failed to publish", e);
        }
        return close(dead, REDRIVEN, actor);
    }

    public DeadLetterEvent discard(String tenantId, long id, String actor) {
        DeadLetterEvent dead = get(tenantId, id);
        requireDead(dead);
        return close(dead, DISCARDED, actor);
    }

    private DeadLetterEvent close(DeadLetterEvent dead, String status, String actor) {
        dead.setStatus(status);
        dead.setResolvedAt(Instant.now());
        dead.setResolvedBy(actor);
        DeadLetterEvent saved = repository.save(dead);
        log.info("Dead letter {} {} by {}", dead.getId(), status, actor);
        refreshDepth();
        return saved;
    }

    private static void requireDead(DeadLetterEvent dead) {
        if (!DEAD.equals(dead.getStatus())) {
            throw new ConflictException("Dead letter " + dead.getId() + " is already " + dead.getStatus());
        }
    }
}
