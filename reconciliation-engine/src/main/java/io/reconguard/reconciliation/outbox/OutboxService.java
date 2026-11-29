package io.reconguard.reconciliation.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.common.logging.TransactionMdc;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.reconciliation.consumer.FailurePublisher;
import io.reconguard.reconciliation.domain.OutboxEvent;
import io.reconguard.reconciliation.repository.OutboxEventRepository;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * G2.1: writes messages to {@code outbox_events} inside the caller's DB transaction. Nothing reaches Kafka from here;
 * {@link OutboxRelay} publishes after commit, so a rolled-back state change never emits a message.
 */
@Service
public class OutboxService {

    public static final String FAILURE_EVENT_TYPE = "TransactionFailureEvent";

    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final OutboxEventRepository repository;
    private final String failuresTopic;

    public OutboxService(OutboxEventRepository repository,
                         @Value("${reconguard.topics.failed-transactions:reconguard.transactions.failures}") String failuresTopic) {
        this.repository = repository;
        this.failuresTopic = failuresTopic;
    }

    /** Queues a failure event for the AI worker (contract: {@link TransactionFailureEvent}, key tenant:correlation). */
    @Transactional
    public OutboxEvent enqueueFailure(String tenantId, TransactionEvent event, String failureReason) {
        TransactionFailureEvent payload = FailurePublisher.toPayload(tenantId, event, failureReason);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(TransactionMdc.TENANT_HEADER, tenantId);
        String correlationId = MDC.get(TransactionMdc.CORRELATION_ID);
        headers.put(TransactionMdc.CORRELATION_HEADER,
                correlationId == null || correlationId.isBlank() ? UUID.randomUUID().toString() : correlationId);
        String traceparent = MDC.get(TransactionMdc.TRACEPARENT);
        if (traceparent != null && !traceparent.isBlank()) {
            headers.put(TransactionMdc.TRACEPARENT_HEADER, traceparent);
        }
        try {
            return repository.save(OutboxEvent.builder()
                    .id(UUID.randomUUID())
                    .tenantId(tenantId)
                    .topic(failuresTopic)
                    .msgKey(FailurePublisher.keyFor(tenantId, event))
                    .eventType(FAILURE_EVENT_TYPE)
                    .payload(JSON.writeValueAsString(payload))
                    .headers(JSON.writeValueAsString(headers))
                    .createdAt(Instant.now())
                    .attempts(0)
                    .build());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize outbox payload for " + event.transactionId(), e);
        }
    }
}
