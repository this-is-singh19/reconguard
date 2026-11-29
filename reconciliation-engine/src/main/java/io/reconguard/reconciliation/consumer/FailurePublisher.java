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
import java.util.UUID;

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

    /**
     * Publishes a {@link TransactionFailureEvent} (the contract consumed by the AI worker).
     * Key is {@code tenantId:orderId}; tenant is also carried in the {@code X-Tenant-Id} header.
     */
    public void publishFailure(String tenantId, TransactionEvent event, String failureReason) {
        TransactionFailureEvent payload = new TransactionFailureEvent(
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

        String key = tenantId + ":" + event.effectiveCorrelationKey();

        // PC.8: correlation/traceparent propagate from the consumer's MDC; sweeper-originated failures have none, so generate.
        String correlationId = MDC.get(TransactionMdc.CORRELATION_ID);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }
        ProducerRecord<String, Object> record = new ProducerRecord<>(failuresTopic, null, key, payload);
        record.headers().add(TransactionMdc.TENANT_HEADER, tenantId.getBytes(StandardCharsets.UTF_8));
        record.headers().add(TransactionMdc.CORRELATION_HEADER, correlationId.getBytes(StandardCharsets.UTF_8));
        String traceparent = MDC.get(TransactionMdc.TRACEPARENT);
        if (traceparent != null && !traceparent.isBlank()) {
            record.headers().add(TransactionMdc.TRACEPARENT_HEADER, traceparent.getBytes(StandardCharsets.UTF_8));
        }

        kafkaTemplate.send(record)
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
}
