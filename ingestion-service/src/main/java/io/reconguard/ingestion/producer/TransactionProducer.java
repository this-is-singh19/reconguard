package io.reconguard.ingestion.producer;

import io.reconguard.common.logging.TransactionMdc;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.ingestion.exception.EventPublishException;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

@Slf4j
@Component
public class TransactionProducer {

    static final String DEFAULT_TOPIC = "reconguard.transactions.raw";
    static final String TENANT_HEADER = "X-Tenant-Id";

    /**
     * Longer than the producer's delivery.timeout.ms (application.yml), so the client has either an ack or a
     * definitive failure before we give up. Giving up earlier could release the idempotency key while the record
     * is still in flight, and the retry would then publish a duplicate.
     */
    private static final Duration PUBLISH_WAIT = Duration.ofSeconds(20);

    private final KafkaTemplate<String, TransactionEvent> kafkaTemplate;

    private final String topicName;

    public TransactionProducer(KafkaTemplate<String, TransactionEvent> kafkaTemplate) {
        this(kafkaTemplate, DEFAULT_TOPIC);
    }

    @Autowired
    public TransactionProducer(KafkaTemplate<String, TransactionEvent> kafkaTemplate,
                               @Value("${reconguard.topics.raw-transactions:" + DEFAULT_TOPIC + "}") String topicName) {
        this.kafkaTemplate = kafkaTemplate;
        this.topicName = topicName;
    }

    /**
     * Publishes a normalized event and waits for the broker's ack (A4.4). Throws {@link EventPublishException} if the
     * broker does not acknowledge, so the caller can release the idempotency key and answer 503.
     * Key is {@code tenantId:correlationKey} (G1.1; the key defaults to orderId) (A3.4, A4.8); the tenant also travels in the {@code X-Tenant-Id} header.
     */
    public void sendTransactionEvent(TransactionEvent event) {
        String messageKey = event.tenantId() + ":" + event.effectiveCorrelationKey();
        // MdcFilter put the request's X-Correlation-Id (or a generated UUID) in the MDC; generate if called outside a request.
        String correlationId = MDC.get(TransactionMdc.CORRELATION_ID);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }
        List<Header> headers = List.of(
                new RecordHeader(TENANT_HEADER, event.tenantId().getBytes(StandardCharsets.UTF_8)),
                new RecordHeader(TransactionMdc.CORRELATION_HEADER, correlationId.getBytes(StandardCharsets.UTF_8)));

        try {
            SendResult<String, TransactionEvent> result = kafkaTemplate
                    .send(new ProducerRecord<>(topicName, null, messageKey, event, headers))
                    .get(PUBLISH_WAIT.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);

            log.info("Delivered to Kafka topic [{}], partition [{}], offset [{}], TxId: {}",
                    topicName, result.getRecordMetadata().partition(),
                    result.getRecordMetadata().offset(), event.transactionId());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EventPublishException("Interrupted while publishing transaction " + event.transactionId(), e);
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            // RuntimeException: send() itself throws (e.g. Kafka TimeoutException when metadata is unavailable)
            // before a future exists. Same outcome as an unacked send: 503, key released, client retries.
            log.error("Failed to publish transaction event to Kafka. TxId: {}", event.transactionId(), e);
            throw new EventPublishException("Broker did not acknowledge transaction " + event.transactionId(), e);
        }
    }
}
