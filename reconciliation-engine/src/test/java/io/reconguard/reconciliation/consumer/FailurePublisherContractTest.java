package io.reconguard.reconciliation.consumer;

import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.common.logging.TransactionMdc;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A2.1: engine publishes a flat TransactionFailureEvent to the single failures topic, keyed tenantId:orderId. */
class FailurePublisherContractTest {

    @Test
    @DisplayName("Publishes TransactionFailureEvent to reconguard.transactions.failures keyed tenant:order and round-trips for the AI worker")
    @SuppressWarnings("unchecked")
    void publishesFailureContract() {
        KafkaTemplate<String, Object> template = mock(KafkaTemplate.class);
        when(template.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.<SendResult<String, Object>>completedFuture(null));
        FailurePublisher publisher = new FailurePublisher(template, "reconguard.transactions.failures");

        Instant ts = Instant.parse("2026-01-01T10:00:00Z");
        TransactionEvent event = new TransactionEvent("tx-1", "tenant-a", "order-7",
                new MonetaryAmount(new BigDecimal("12.5000"), "USD"), TransactionEventType.PAYMENT, ts);

        MDC.put(TransactionMdc.CORRELATION_ID, "corr-123");
        MDC.put(TransactionMdc.TRACEPARENT, "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
        try {
            publisher.publishFailure("tenant-a", event, "Unmatched window expiration");
        } finally {
            MDC.clear();
        }

        ArgumentCaptor<ProducerRecord<String, Object>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(template).send(sent.capture());
        ProducerRecord<String, Object> rec = sent.getValue();
        assertThat(rec.topic()).isEqualTo("reconguard.transactions.failures");
        assertThat(rec.key()).isEqualTo("tenant-a:order-7");
        // PC.8 headers
        assertThat(header(rec, "X-Tenant-Id")).isEqualTo("tenant-a");
        assertThat(header(rec, "X-Correlation-Id")).isEqualTo("corr-123");
        assertThat(header(rec, "traceparent")).isEqualTo("00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
        assertThat(rec.value()).isInstanceOf(TransactionFailureEvent.class);

        // Wire round-trip using the AI worker's deserialization settings (type headers ignored, trusted package).
        byte[] bytes;
        try (JsonSerializer<Object> serializer = new JsonSerializer<>()) {
            bytes = serializer.serialize("reconguard.transactions.failures", rec.value());
        }
        try (JsonDeserializer<TransactionFailureEvent> deserializer = new JsonDeserializer<>(TransactionFailureEvent.class)) {
            deserializer.addTrustedPackages("io.reconguard.common.event");
            deserializer.setUseTypeHeaders(false);
            TransactionFailureEvent received = deserializer.deserialize("reconguard.transactions.failures", bytes);
            assertThat(received.transactionId()).isEqualTo("tx-1");
            assertThat(received.tenantId()).isEqualTo("tenant-a");
            assertThat(received.orderId()).isEqualTo("order-7");
            assertThat(received.amount()).isEqualByComparingTo("12.5");
            assertThat(received.currency()).isEqualTo("USD");
            assertThat(received.status()).isEqualTo("FAILED");
            assertThat(received.failureReason()).isEqualTo("Unmatched window expiration");
            assertThat(received.eventTimestamp()).isEqualTo(ts);
        }
    }

    @Test
    @DisplayName("Generates a correlation id and omits traceparent when none is in scope (sweeper path)")
    @SuppressWarnings("unchecked")
    void generatesCorrelationWhenAbsent() {
        KafkaTemplate<String, Object> template = mock(KafkaTemplate.class);
        when(template.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.<SendResult<String, Object>>completedFuture(null));
        FailurePublisher publisher = new FailurePublisher(template, "reconguard.transactions.failures");
        TransactionEvent event = new TransactionEvent("tx-2", "tenant-a", "order-8",
                new MonetaryAmount(new BigDecimal("1.00"), "USD"), TransactionEventType.ORDER, Instant.now());

        MDC.clear();
        publisher.publishFailure("tenant-a", event, "x");

        ArgumentCaptor<ProducerRecord<String, Object>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(template).send(sent.capture());
        assertThat(header(sent.getValue(), "X-Correlation-Id")).isNotBlank();
        assertThat(sent.getValue().headers().lastHeader("traceparent")).isNull();
    }

    private static String header(ProducerRecord<String, Object> rec, String name) {
        var h = rec.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }
}
