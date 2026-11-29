package io.reconguard.reconciliation.consumer;

import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.common.logging.TransactionMdc;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.reconciliation.metrics.ReconMetrics;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class FailurePublisher {

    private static final Logger log = LoggerFactory.getLogger(FailurePublisher.class);
    private static final String STATUS_FAILED = "FAILED";

    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final String failuresTopic;
    private ReconMetrics metrics;

    @Autowired(required = false)
    public void setMetrics(ReconMetrics metrics) {
        this.metrics = metrics;
    }

    public FailurePublisher(
            KafkaTemplate<String, Object> kafkaTemplate,
            @Value("${reconguard.topics.failed-transactions:reconguard.transactions.failures}") String failuresTopic) {
        this.kafkaTemplate = kafkaTemplate;
        this.failuresTopic = failuresTopic;
    }

    /** Builds the failure contract payload (shared by the direct path and the outbox, G2.1). */
    public static TransactionFailureEvent toPayload(String tenantId, TransactionEvent event, String failureReason) {
        return new TransactionFailureEvent(
                event.transactionId(),
                tenantId,
                event.orderId(),
                event.monetaryAmount() != null ? event.monetaryAmount().value() : null,
                event.monetaryAmount() != null ? event.monetaryAmount().currency() : null,
                STATUS_FAILED,
                failureReason,
                event.timestamp(),
                event.gateway(),
                event.errorCode(),
                event.region()
        );
    }

    public static String keyFor(String tenantId, TransactionEvent event) {
        return tenantId + ":" + event.effectiveCorrelationKey();
    }

    /**
     * Publishes a {@link TransactionFailureEvent} (the contract consumed by the AI worker) fire-and-forget.
     * Key is {@code tenantId:orderId}; tenant is also carried in the {@code X-Tenant-Id} header.
     * Production failure emission goes through the outbox (G2.1); this direct path remains for tools and tests.
     */
    public void publishFailure(String tenantId, TransactionEvent event, String failureReason) {
        TransactionFailureEvent payload = toPayload(tenantId, event, failureReason);
        String key = keyFor(tenantId, event);

        // PC.8: correlation/traceparent propagate from the consumer's MDC; sweeper-originated failures have none, so generate.
        String correlationId = MDC.get(TransactionMdc.CORRELATION_ID);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(TransactionMdc.TENANT_HEADER, tenantId);
        headers.put(TransactionMdc.CORRELATION_HEADER, correlationId);
        String traceparent = MDC.get(TransactionMdc.TRACEPARENT);
        if (traceparent != null && !traceparent.isBlank()) {
            headers.put(TransactionMdc.TRACEPARENT_HEADER, traceparent);
        }

        kafkaTemplate.send(record(failuresTopic, key, payload, headers))
                .whenComplete((result, ex) -> {
                    if (metrics != null) {
                        metrics.failurePublished(tenantId, ex == null);
                    }
                    if (ex == null) {
                        log.info("Published failure to topic {} for transactionId: {}", failuresTopic, event.transactionId());
                    } else {
                        log.error("Failed to publish failure to topic {} for transactionId: {}", failuresTopic, event.transactionId(), ex);
                    }
                });
    }

    /** G2.1: used by the outbox relay. Waits for the broker ack and throws on failure so the row stays unpublished. */
    public void sendBlocking(String topic, String key, TransactionFailureEvent payload, Map<String, String> headers,
                             String tenantId, long timeout, TimeUnit unit) throws Exception {
        try {
            kafkaTemplate.send(record(topic, key, payload, headers)).get(timeout, unit);
        } catch (Exception e) {
            if (metrics != null) {
                metrics.failurePublished(tenantId, false);
            }
            throw e;
        }
        if (metrics != null) {
            metrics.failurePublished(tenantId, true);
        }
        log.info("Relayed failure to topic {} for transactionId: {}", topic, payload.transactionId());
    }

    private static ProducerRecord<String, Object> record(String topic, String key, Object payload, Map<String, String> headers) {
        ProducerRecord<String, Object> record = new ProducerRecord<>(topic, null, key, payload);
        headers.forEach((name, value) -> record.headers().add(name, value.getBytes(StandardCharsets.UTF_8)));
        return record;
    }
}
