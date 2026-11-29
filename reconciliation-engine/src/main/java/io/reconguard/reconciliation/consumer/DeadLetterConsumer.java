package io.reconguard.reconciliation.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.reconguard.common.logging.TransactionMdc;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.multitenancy.TenantContext;
import io.reconguard.reconciliation.config.KafkaConsumerConfig;
import io.reconguard.reconciliation.domain.DeadLetterEvent;
import io.reconguard.reconciliation.metrics.ReconMetrics;
import io.reconguard.reconciliation.repository.DeadLetterEventRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Slf4j
@Component
public class DeadLetterConsumer {

    private final DeadLetterEventRepository deadLetterEventRepository;
    private final ReconMetrics metrics;
    private final ObjectMapper objectMapper;

    public DeadLetterConsumer(DeadLetterEventRepository deadLetterEventRepository, ReconMetrics metrics,
                              ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.metrics = metrics;
        this.deadLetterEventRepository = deadLetterEventRepository;
    }

    @KafkaListener(
            topics = "${reconguard.topics.raw-transactions}.DLQ",
            groupId = "${reconguard.kafka.dlq-group-id}",
            containerFactory = KafkaConsumerConfig.TRANSACTION_EVENT_LISTENER_FACTORY
    )
    public void consumeDeadLetter(
            @Payload TransactionEvent event,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String dlqTopic,
            @Header(name = "kafka_dlt-original-topic", required = false) byte[] originalTopic,
            @Header(name = "kafka_dlt-exception-message", required = false) byte[] exceptionMessage,
            @Header(name = "kafka_dlt-exception-stacktrace", required = false) byte[] stackTrace,
            @Header(name = KafkaHeaders.RECEIVED_KEY, required = false) String key
    ) {
        try (TransactionMdc ignored = TransactionMdc.open(
                event != null ? event.tenantId() : null,
                event != null ? event.orderId() : null,
                event != null ? event.transactionId() : null)) {
            handleDeadLetter(event, dlqTopic, originalTopic, exceptionMessage, stackTrace, key);
        }
    }

    private void handleDeadLetter(TransactionEvent event, String dlqTopic, byte[] originalTopic, byte[] exceptionMessage,
                                  byte[] stackTrace, String key) {
        try {
            if (event != null && event.tenantId() != null) {
                TenantContext.setTenantId(event.tenantId());
            }
            String originalTopicName =
                    originalTopic != null ? sourceTopic(new String(originalTopic)) : "UNKNOWN";

            String failureReason =
                    exceptionMessage != null ? new String(exceptionMessage) : "UNKNOWN";
            log.error(
                    "ALERT [DLQ-RECEIVED]: Poison pill transaction trapped in Dead Letter Queue! " +
                            "TxId: {}, Tenant: {}, DLQ Topic: {}, Original Topic: {}, Failure Cause: {}",
                    event != null ? event.transactionId() : "UNKNOWN",
                    event != null ? event.tenantId() : "UNKNOWN",
                    dlqTopic,
                    originalTopicName,
                    failureReason
            );

            // A3.3: persist so operators can inspect and replay (G3.4). Failure here is logged, not retried.
            deadLetterEventRepository.save(DeadLetterEvent.builder()
                    .tenantId(event != null ? event.tenantId() : null)
                    .orderId(event != null ? event.orderId() : null)
                    .transactionId(event != null ? event.transactionId() : null)
                    .originalTopic(originalTopic != null ? sourceTopic(new String(originalTopic)) : null)
                    .dlqTopic(dlqTopic)
                    .failureReason(exceptionMessage != null ? new String(exceptionMessage) : null)
                    .receivedAt(Instant.now())
                    .payload(toJson(event))
                    .messageKey(key)
                    .stackSummary(summarise(stackTrace))
                    .status("DEAD")
                    .build());
            metrics.dlqPersisted(event != null ? event.tenantId() : null);

        } finally {
            TenantContext.clear();
        }
    }

    private String toJson(TransactionEvent event) {
        if (event == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(event);
        } catch (Exception e) {
            log.warn("Could not serialise dead-lettered event {} for re-drive", event.transactionId(), e);
            return null;
        }
    }

    /** First lines of the stack trace, bounded, so operators see the cause without a megabyte column. */
    static String summarise(byte[] stackTrace) {
        if (stackTrace == null) {
            return null;
        }
        String[] lines = new String(stackTrace, java.nio.charset.StandardCharsets.UTF_8).split("\\R", 9);
        String joined = String.join("\n", java.util.Arrays.copyOf(lines, Math.min(lines.length, 8)));
        return joined.length() > 2000 ? joined.substring(0, 2000) : joined;
    }

    /** G3.2: a record that failed on a retry topic carries that topic as "original"; report the real source topic. */
    static String sourceTopic(String topic) {
        return topic.replaceFirst("-retry-\\d+$", "");
    }
}
